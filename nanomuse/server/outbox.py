"""Durable hand-off of scheduled work to the in-memory thread queues."""

from __future__ import annotations

import sqlite3
import sys
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import BinaryIO


def _now() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


@dataclass(frozen=True)
class Delivery:
    id: str
    source_key: str
    kind: str
    source_id: str
    occurrence: str
    thread: str
    text: str
    label: str
    status: str


class DeliveryOutbox:
    """One attempt per occurrence. Pending means no worker has been allowed to act.

    No database can know whether a remote effect happened between dispatch and a crash.
    Only pending work is requeued; interrupted attempts retain their identity and are
    reported as indeterminate. Source acknowledgements are independently recoverable.
    """

    def __init__(self, path: Path | str):
        self._lock_path = Path(f"{path}.writer")
        self._writer: BinaryIO | None = None
        self._conn = sqlite3.connect(str(path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row

    def _prepare_schema(self) -> None:
        with self._conn:
            self._conn.execute("BEGIN IMMEDIATE")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS scheduled_deliveries (
                    id TEXT PRIMARY KEY,
                    source_key TEXT NOT NULL UNIQUE,
                    kind TEXT NOT NULL,
                    source_id TEXT NOT NULL,
                    occurrence TEXT NOT NULL,
                    thread TEXT NOT NULL,
                    text TEXT NOT NULL,
                    label TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'pending',
                    finalized INTEGER NOT NULL DEFAULT 0,
                    created_at TEXT NOT NULL,
                    completed_at TEXT NOT NULL DEFAULT ''
                )
                """
            )
            version = self._conn.execute("PRAGMA user_version").fetchone()[0]
            if version == 0:
                # Previously even live attempts stayed pending. Conservatively quarantine
                # these rows instead of silently repeating a possible external effect.
                self._conn.execute(
                    "UPDATE scheduled_deliveries SET status='indeterminate', completed_at=? "
                    "WHERE status='pending'",
                    (_now(),),
                )
                self._conn.execute("PRAGMA user_version=1")
            elif version != 1:
                raise RuntimeError("Unsupported scheduled delivery database version.")

    def acquire_writer(self) -> None:
        """Only a service holding the OS lock may recover work in this data directory.

        The lock follows the descriptor, not a timeout or PID file. Do not unlink it:
        another process could then lock a different file at the same path.
        """
        if self._writer is not None:
            return
        lock = self._lock_path.open("a+b")
        try:
            if sys.platform == "win32":
                import msvcrt

                lock.seek(0)
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl

                fcntl.flock(lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            lock.close()
            raise RuntimeError("Cannot start: the scheduled delivery writer is locked.") from exc
        try:
            self._prepare_schema()
        except BaseException:
            lock.close()
            raise
        self._writer = lock

    @property
    def owns_writer(self) -> bool:
        return self._writer is not None

    def _require_writer(self) -> None:
        if not self.owns_writer:
            raise RuntimeError("Scheduled delivery dispatch requires the writer lock.")

    def recover_interrupted(self) -> None:
        self._require_writer()
        with self._conn:
            self._conn.execute(
                "UPDATE scheduled_deliveries SET status='indeterminate', completed_at=? "
                "WHERE status='running'",
                (_now(),),
            )

    def claim(
        self,
        source_key: str,
        *,
        kind: str,
        source_id: str,
        occurrence: str,
        thread: str,
        text: str,
        label: str,
        begin_immediately: bool = False,
    ) -> Delivery | None:
        """Reserve a queue entry, or admit a direct call with no intermediate queue."""
        self._require_writer()
        delivery_id = "d_" + uuid.uuid4().hex
        with self._conn:
            cur = self._conn.execute(
                "INSERT INTO scheduled_deliveries "
                "(id,source_key,kind,source_id,occurrence,thread,text,label,created_at,status) "
                "SELECT ?,?,?,?,?,?,?,?,?,? WHERE NOT EXISTS ("
                "SELECT 1 FROM scheduled_deliveries WHERE ?='goal' AND kind='goal' AND source_id=? "
                "AND (status IN ('pending','running') OR (status='indeterminate' AND finalized=0))"
                ") ON CONFLICT(source_key) DO NOTHING",
                (
                    delivery_id,
                    source_key,
                    kind,
                    source_id,
                    occurrence,
                    thread,
                    text,
                    label,
                    _now(),
                    "running" if begin_immediately else "pending",
                    kind,
                    source_id,
                ),
            )
        return self.get(delivery_id) if cur.rowcount else None

    def get(self, delivery_id: str) -> Delivery | None:
        row = self._conn.execute(
            "SELECT * FROM scheduled_deliveries WHERE id=?", (delivery_id,)
        ).fetchone()
        return self._delivery(row) if row else None

    def pending(self) -> list[Delivery]:
        rows = self._conn.execute(
            "SELECT * FROM scheduled_deliveries WHERE status='pending' ORDER BY created_at,rowid"
        ).fetchall()
        return [self._delivery(row) for row in rows]

    def begin(self, delivery_id: str) -> bool:
        """Commit admission before any provider call or tool effect."""
        self._require_writer()
        with self._conn:
            cur = self._conn.execute(
                "UPDATE scheduled_deliveries SET status='running' WHERE id=? AND status='pending'",
                (delivery_id,),
            )
        return cur.rowcount == 1

    def complete(self, delivery_id: str) -> Delivery | None:
        return self._finish(delivery_id, "done")

    def interrupt(self, delivery_id: str) -> Delivery | None:
        return self._finish(delivery_id, "indeterminate")

    def discard(self, delivery_id: str) -> Delivery | None:
        return self._finish(delivery_id, "cancelled", before="pending")

    def _finish(self, delivery_id: str, status: str, before: str = "running") -> Delivery | None:
        self._require_writer()
        with self._conn:
            cur = self._conn.execute(
                "UPDATE scheduled_deliveries SET status=?, completed_at=? WHERE id=? AND status=?",
                (status, _now(), delivery_id, before),
            )
        return self.get(delivery_id) if cur.rowcount else None

    def unfinalized(self) -> list[Delivery]:
        rows = self._conn.execute(
            "SELECT * FROM scheduled_deliveries WHERE status IN ('done','indeterminate','cancelled') "
            "AND finalized=0 ORDER BY completed_at,rowid"
        ).fetchall()
        return [self._delivery(row) for row in rows]

    def finalized(self, delivery_id: str) -> None:
        self._require_writer()
        with self._conn:
            self._conn.execute(
                "UPDATE scheduled_deliveries SET finalized=1 "
                "WHERE id=? AND status IN ('done','indeterminate','cancelled')",
                (delivery_id,),
            )

    def close(self) -> None:
        try:
            self._conn.close()
        finally:
            if self._writer is not None:
                self._writer.close()
                self._writer = None

    @staticmethod
    def _delivery(row: sqlite3.Row) -> Delivery:
        return Delivery(
            id=row["id"],
            source_key=row["source_key"],
            kind=row["kind"],
            source_id=row["source_id"],
            occurrence=row["occurrence"],
            thread=row["thread"],
            text=row["text"],
            label=row["label"],
            status=row["status"],
        )


__all__ = ["Delivery", "DeliveryOutbox"]
