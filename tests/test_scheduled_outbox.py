from __future__ import annotations

import multiprocessing
import sqlite3
from contextlib import closing
from multiprocessing.synchronize import Event
from pathlib import Path

import pytest

from nanomuse.server.outbox import DeliveryOutbox


def _claim(store: DeliveryOutbox, occurrence: str = "2026-10-23T09:00:00+00:00"):
    return store.claim(
        f"reminder:r_1:{occurrence}",
        kind="reminder",
        source_id="r_1",
        occurrence=occurrence,
        thread="main",
        text="run it",
        label="Reminder: run it",
    )


def test_never_started_delivery_is_recovered(tmp_path: Path):
    path = tmp_path / "outbox.db"
    with closing(DeliveryOutbox(path)) as store:
        store.acquire_writer()
        claimed = _claim(store)
        assert claimed is not None

    with closing(DeliveryOutbox(path)) as recovered:
        recovered.acquire_writer()
        recovered.recover_interrupted()
        assert recovered.pending() == [claimed]
        assert _claim(recovered) is None, "the occurrence idempotency key is stable"


def test_completed_delivery_is_not_replayed_and_source_ack_can_resume(tmp_path: Path):
    path = tmp_path / "outbox.db"
    with closing(DeliveryOutbox(path)) as store:
        store.acquire_writer()
        claimed = _claim(store)
        assert claimed is not None
        assert store.complete(claimed.id) is None  # completion cannot bypass admission
        assert store.begin(claimed.id)
        done = store.complete(claimed.id)
        assert done is not None and done.status == "done"

    with closing(DeliveryOutbox(path)) as recovered:
        recovered.acquire_writer()
        assert recovered.pending() == []
        assert not recovered.begin(claimed.id)
        assert recovered.unfinalized() == [done]
        recovered.finalized(claimed.id)
        assert recovered.unfinalized() == []


def _start_work(path: Path, delivery_id: str, admitted: Event, release: Event):
    with closing(DeliveryOutbox(path)) as store:
        store.acquire_writer()
        assert store.begin(delivery_id)
        # This is a local witness for a non-idempotent effect, not a real provider call.
        (path.parent / "effect.txt").write_text("one effect\n", encoding="utf-8")
        admitted.set()
        release.wait(timeout=20)


def test_crash_releases_writer_but_does_not_repeat_admitted_effect(tmp_path: Path):
    path = tmp_path / "outbox.db"
    with closing(DeliveryOutbox(path)) as store:
        store.acquire_writer()
        running = _claim(store)
        pending = _claim(store, "2026-10-24T09:00:00+00:00")
    assert running and pending
    ctx = multiprocessing.get_context("spawn")
    admitted, release = ctx.Event(), ctx.Event()
    worker = ctx.Process(target=_start_work, args=(path, running.id, admitted, release))
    worker.start()
    try:
        assert admitted.wait(timeout=12)
        with closing(DeliveryOutbox(path)) as peer:
            with pytest.raises(RuntimeError, match="writer is locked"):
                peer.acquire_writer()
            with pytest.raises(RuntimeError, match="requires the writer lock"):
                peer.recover_interrupted()
            with pytest.raises(RuntimeError, match="requires the writer lock"):
                peer.begin(pending.id)
            with pytest.raises(RuntimeError, match="requires the writer lock"):
                _claim(peer)
        worker.kill()
        worker.join(timeout=8)
        assert worker.exitcode not in (0, None)
    finally:
        if worker.is_alive():
            worker.kill()
        worker.join()
        worker.close()

    with closing(DeliveryOutbox(path)) as recovered:
        recovered.acquire_writer()
        recovered.recover_interrupted()
        recovered.recover_interrupted()
        assert recovered.pending() == [pending]
        uncertain = recovered.unfinalized()
        assert [(d.id, d.status) for d in uncertain] == [(running.id, "indeterminate")]
        assert not recovered.begin(running.id)
        assert _claim(recovered) is None
        assert (tmp_path / "effect.txt").read_text(encoding="utf-8") == "one effect\n"


def test_legacy_pending_is_uncertain_but_done_history_is_preserved(tmp_path: Path):
    path = tmp_path / "outbox.db"
    with closing(DeliveryOutbox(path)) as store:
        store.acquire_writer()
        delivery = _claim(store)
        finished = _claim(store, "2026-10-24T09:00:00+00:00")
        assert delivery and finished and store.begin(finished.id)
        assert store.complete(finished.id)
        store.finalized(finished.id)
    with closing(sqlite3.connect(path)) as conn, conn:
        conn.execute("PRAGMA user_version=0")  # old schema used the same columns
    with closing(DeliveryOutbox(path)) as migrated:
        migrated.acquire_writer()
        assert migrated.pending() == []
        assert [(d.id, d.status) for d in migrated.unfinalized()] == [
            (delivery.id, "indeterminate")
        ]
        done = migrated.get(finished.id)
        assert done is not None and done.status == "done"
        assert _claim(migrated) is None


def test_discard_makes_queued_work_terminal(tmp_path: Path):
    with closing(DeliveryOutbox(tmp_path / "outbox.db")) as store:
        store.acquire_writer()
        claimed = _claim(store)
        assert claimed is not None
        dropped = store.discard(claimed.id)
        assert dropped is not None and dropped.status == "cancelled"
        assert store.pending() == []
        assert store.unfinalized() == [dropped]
        assert not store.begin(claimed.id)
        assert store.discard(claimed.id) is None


async def test_terminal_only_runs_a_goal_after_admission_and_recovery(settings):
    from nanomuse.app import NanoMuseApp
    from nanomuse.llm.mock import MockLLM
    from nanomuse.schema import LLMResponse
    from nanomuse.ui import HeadlessUI

    llm = MockLLM([LLMResponse(content="Synthetic progress")])
    async with NanoMuseApp(settings, ui=HeadlessUI(), llm=llm) as app:
        old = app.goals.create("Interrupted goal", steps=["Review old effects"])
        fresh = app.goals.create("New goal", steps=["Read the fixture"])
        with closing(DeliveryOutbox(settings.data_dir / "scheduled-deliveries.db")) as outbox:
            outbox.acquire_writer()
            delivery = outbox.claim(
                f"goal:{old.id}:past",
                kind="goal",
                source_id=old.id,
                occurrence="past",
                thread="main",
                text="old attempt",
                label="Fixture",
            )
            assert delivery and outbox.begin(delivery.id)
        with pytest.raises(ValueError, match="is paused"):
            await app.advance_goal(old.id)
        assert llm.calls == []
        assert await app.advance_goal(fresh.id) == "Synthetic progress"
        assert len(llm.calls) == 1
