"""The Runtime's SQLite memories can change while a model call is in flight."""

from __future__ import annotations

import asyncio
import json
import secrets
import sqlite3
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager, closing
from pathlib import Path
from typing import Any

import httpx
import pytest

from nanomuse.config import LLMSettings, MemorySettings, Settings
from nanomuse.llm import MockLLM
from nanomuse.memory import Embedder, MemoryIndex, MemoryStore
from nanomuse.memory.consolidate import plan
from nanomuse.memory.store import MemoryItem, content_hash
from nanomuse.schema import LLMResponse, Message
from nanomuse.server.api import create_app
from nanomuse.server.service import MuseService


class _PausedTidy(MockLLM):
    def __init__(self) -> None:
        super().__init__()
        self.waiting = asyncio.Event()
        self.release = asyncio.Event()

    async def ask_complete(self, messages: list[Message], **kwargs: Any) -> LLMResponse:
        response = await super().ask_complete(messages, **kwargs)
        self.waiting.set()
        await asyncio.wait_for(self.release.wait(), timeout=5)
        return response


@asynccontextmanager
async def _memory_api(
    settings: Settings, llm: MockLLM
) -> AsyncIterator[tuple[httpx.AsyncClient, MemoryStore]]:
    settings.server.token = secrets.token_urlsafe(24)
    settings.server.update_check = False
    settings.memory.embeddings = "off"
    settings.cloud.required = False
    settings.cloud.base_url = ""
    settings.hub.enabled = False
    service = MuseService(settings, llm=llm)
    service.profile.proactivity = "off"
    service.set_feed_instructions(daily=False)
    store = service.app.memory
    assert store is not None
    app = create_app(settings, service)
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app),
            base_url="http://127.0.0.1",
            headers={"Authorization": f"Bearer {settings.server.token}"},
        ) as client,
    ):
        yield client, store


@pytest.mark.parametrize("dry_run", [False, True], ids=["apply", "preview"])
async def test_tidy_skips_sources_changed_in_flight_and_keeps_their_latest_state(
    settings: Settings, dry_run: bool
) -> None:
    llm = _PausedTidy()
    async with _memory_api(settings, llm) as (client, store):
        erase = store.add("Archive marker sequoia", source="user")
        keep = store.add("Archive label blue")
        edited_merge = store.add("Workshop label green")
        keep_merge = store.add("Workshop label yellow")
        edited_drop = store.add("Asked for yesterday's schedule")
        drop = store.add("Asked for a one-off example")
        llm.script.append(
            LLMResponse(
                content=json.dumps(
                    [
                        {
                            "op": "merge",
                            "ids": [erase.id, keep.id],
                            "content": "Archive marker sequoia and label blue",
                        },
                        {
                            "op": "merge",
                            "ids": [edited_merge.id, keep_merge.id],
                            "content": "Workshop label green and yellow",
                        },
                        {"op": "drop", "id": edited_drop.id},
                        {"op": "drop", "id": drop.id},
                    ]
                )
            )
        )
        task = asyncio.create_task(client.post("/api/memory/tidy", params={"dry_run": dry_run}))
        try:
            await asyncio.wait_for(llm.waiting.wait(), timeout=3)
            assert erase.content in llm.calls[0]["messages"][0].content
            assert (await client.delete(f"/api/memory/{erase.id}")).status_code == 200
            with closing(MemoryStore(settings.memory_db)) as editor:
                assert editor.update(edited_merge.id, "Workshop label violet") is not None
                assert (
                    editor.update(edited_drop.id, "Reviews the schedule every Monday") is not None
                )
            (forgotten,) = store.history()
            assert forgotten.action == "forget"
        finally:
            llm.release.set()
            response = await asyncio.wait_for(task, timeout=5)

        assert response.status_code == 200
        report = response.json()
        assert (
            not report["merged"] and "sequoia" not in response.text and "green" not in response.text
        )
        assert len(report["skipped"]) == 3
        assert all("changed while planning" in entry for entry in report["skipped"])
        assert store.get(keep.id) == keep and store.get(keep_merge.id) == keep_merge
        if dry_run:
            assert report["changed"] == 0
            assert [op["ids"] for op in report["planned"]] == [[drop.id]]
            assert store.get_meta("tidied_at") == "" and store.history() == [forgotten]
        else:
            assert report["changed"] == 1
            assert report["dropped"][0]["before"][0]["id"] == drop.id
            assert [change.action for change in store.history()] == ["drop", "forget"]
            feed = (await client.get("/api/feed")).json()
            assert [(post["title"], drop.content in post["text"]) for post in feed] == [
                ("Tidied memory", True)
            ]
            assert "sequoia" not in feed[0]["text"] and "green" not in feed[0]["text"]

    # A fresh service opens the same SQLite store. Only an explicit Undo brings it back.
    async with _memory_api(settings, MockLLM()) as (client, store):
        response = await client.get("/api/memory")
        assert response.status_code == 200
        active = {row["id"]: row["content"] for row in response.json()}
        expected = {
            keep.id: keep.content,
            keep_merge.id: keep_merge.content,
            edited_merge.id: "Workshop label violet",
            edited_drop.id: "Reviews the schedule every Monday",
        }
        if dry_run:
            expected[drop.id] = drop.content
        assert active == expected
        assert not store.search("sequoia")
        undo = await client.post(f"/api/memory/changes/{forgotten.id}/restore")
        assert undo.status_code == 200 and undo.json()["restored"]
        assert store.search("sequoia") == [erase]


def test_merge_requires_all_source_ids(tmp_path: Path) -> None:
    with closing(MemoryStore(tmp_path / "memory.db")) as store:
        a = store.add("Archive marker sequoia")
        b = store.add("Archive label blue")
        for ids in ([a.id, b.id, "m_missing"], 1):
            reply = json.dumps([{"op": "merge", "ids": ids, "content": a.content}])
            ops, skipped = plan(store.all(), reply)
            assert not ops and len(skipped) == 1
        assert store.replace([a.id, "m_missing"], a.content) is None
        assert store.get(a.id) == a and store.get(b.id) == b and store.history() == []


@pytest.mark.parametrize("operation", ["replace", "drop"])
def test_validate_and_write_hold_the_same_sqlite_writer_lock(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, operation: str
) -> None:
    path = tmp_path / "memory.db"
    with (
        closing(MemoryStore(path)) as store,
        closing(sqlite3.connect(path, timeout=0)) as competing,
    ):
        a = store.add("Workshop label green")
        b = store.add("Workshop label blue")
        get = store.get
        checked: list[str] = []

        def read_then_compete(mid: str) -> MemoryItem | None:
            item = get(mid)
            with pytest.raises(sqlite3.OperationalError, match="database is locked"), competing:
                competing.execute("UPDATE memories SET content = 'other edit' WHERE id = ?", (mid,))
            checked.append(mid)
            return item

        monkeypatch.setattr(store, "get", read_then_compete)
        if operation == "replace":
            change = store.replace([a.id, b.id], "Workshop label green and blue")
            assert checked == [a.id, b.id]
        else:
            change = store.drop(a.id)
            assert checked == [a.id]
        assert change is not None and store.history() == [change]


@pytest.mark.parametrize("operation", ["replace", "drop", "forget", "forget_matching", "restore"])
def test_memory_changes_roll_back_if_the_log_cannot_be_saved(
    tmp_path: Path, operation: str
) -> None:
    path = tmp_path / "memory.db"
    with closing(MemoryStore(path)) as store:
        a = store.add("Archive marker sequoia")
        b = store.add("Archive label blue")
        combined = "Archive marker sequoia and label blue"
        undo_id = ""
        if operation == "restore":
            merge = store.replace([a.id, b.id], combined)
            assert merge is not None
            undo_id = merge.id
        before = {m.id: m.content for m in store.all()}
        vectors = {mid: (content_hash(text), [1.0]) for mid, text in before.items()}
        store.put_vectors("fixture", vectors)
        history = store.history()
        verb = "UPDATE" if operation == "restore" else "INSERT"
        store._conn.execute(
            f"CREATE TRIGGER reject_memory_log BEFORE {verb} ON memory_log "
            "BEGIN SELECT RAISE(ABORT, 'fixture log write failed'); END;"
        )
        with pytest.raises(sqlite3.IntegrityError, match="fixture log write failed"):
            if operation == "replace":
                store.replace([a.id, b.id], combined)
            elif operation == "drop":
                store.drop(a.id)
            elif operation == "forget":
                store.forget(a.id)
            elif operation == "forget_matching":
                store.forget_matching("Archive")
            else:
                store.restore(undo_id)
        # This later, unrelated commit must not publish the failed change.
        store.set_meta("after_failure", "reached")
    with closing(MemoryStore(path)) as reopened:
        assert {m.id: m.content for m in reopened.all()} == before
        assert reopened.vectors("fixture") == vectors
        assert reopened.history() == history and reopened.get_meta("after_failure") == "reached"


class _PausedEmbeddings(Embedder):
    def __init__(self, query: str, pause_batch: bool, fail_query: bool) -> None:
        super().__init__(
            MemorySettings(embedding_model="fixture"), LLMSettings(base_url="http://127.0.0.1:9/v1")
        )
        self.query = query
        self.pause_batch = pause_batch
        self.fail_query = fail_query
        self.waiting = asyncio.Event()
        self.release = asyncio.Event()
        self.requests: list[list[str]] = []

    async def embed(self, texts: list[str]) -> list[list[float]] | None:
        self.requests.append(list(texts))
        is_query = texts == [self.query]
        if self.pause_batch != is_query and not self.waiting.is_set():
            self.waiting.set()
            await asyncio.wait_for(self.release.wait(), timeout=5)
        if is_query and self.fail_query:
            return None
        return [[1.0, 0.0] if "sequoia" in text.lower() else [0.0, 1.0] for text in texts]


@pytest.mark.parametrize("case", ["index", "keyword-fallback", "recent-fallback", "closest"])
async def test_recall_does_not_use_old_memory_after_waiting_for_embeddings(
    tmp_path: Path, case: str
) -> None:
    path = tmp_path / "memory.db"
    query = "work notes" if case == "recent-fallback" else "sequoia"
    embeddings = _PausedEmbeddings(query, case == "index", case.endswith("fallback"))
    try:
        with closing(MemoryStore(path)) as store:
            kept = store.add("Prefers early mornings")
            changed = store.add("Old sequoia schedule")
            erased = store.add("Obsolete sequoia marker")
            index = store.index = MemoryIndex(store, embeddings)

            async def recall() -> dict[str, str]:
                if case == "recent-fallback":
                    items = await store.relevant_async(query, limit=2)
                elif case == "closest":
                    items = [item for _, item in await index.closest(query)]
                else:
                    items = await store.search_async(query)
                return {item.id: item.content for item in items}

            task = asyncio.create_task(recall())
            try:
                await asyncio.wait_for(embeddings.waiting.wait(), timeout=3)
                with closing(MemoryStore(path)) as editor:
                    assert editor.forget(erased.id)
                    new = editor.update(changed.id, "New sequoia schedule")
                    assert new is not None
            finally:
                embeddings.release.set()
                active = await asyncio.wait_for(task, timeout=5)

            assert erased.id not in active
            if case == "closest":
                # There is no current vector for the edit yet.
                assert active == {kept.id: kept.content}
            elif case == "recent-fallback":
                assert active == {kept.id: kept.content, new.id: new.content}
            else:
                assert active.get(new.id) == new.content
            status = index.status()
            assert status["indexed"] == 1 and status["total"] == 2
        with closing(MemoryStore(path)) as reopened:
            assert reopened.search("sequoia") == [new]
            vectors = reopened.vectors(embeddings.model)
            assert set(vectors) == {kept.id}
    finally:
        await embeddings.close()


async def test_queued_index_reads_current_text_without_pruning_other_live_vectors(
    tmp_path: Path,
) -> None:
    path = tmp_path / "memory.db"
    embeddings = _PausedEmbeddings("sequoia", pause_batch=True, fail_query=False)
    try:
        with closing(MemoryStore(path)) as store:
            kept = store.add("Prefers early mornings")
            changed = store.add("Old sequoia schedule")
            erased = store.add("Obsolete sequoia marker")
            index = MemoryIndex(store, embeddings)
            queued = asyncio.Event()

            async def index_subset() -> bool:
                queued.set()
                return await index.ensure([changed, erased])

            first = asyncio.create_task(index.ensure([kept, changed, erased]))
            tasks = [first]
            try:
                await asyncio.wait_for(embeddings.waiting.wait(), timeout=3)
                tasks.append(asyncio.create_task(index_subset()))
                await asyncio.wait_for(queued.wait(), timeout=3)
                with closing(MemoryStore(path)) as editor:
                    assert editor.forget(erased.id)
                    new = editor.update(changed.id, "New sequoia schedule")
                    assert new is not None
            finally:
                embeddings.release.set()
                indexed = await asyncio.wait_for(asyncio.gather(*tasks), timeout=5)

            assert indexed == [True, True]
            assert set(embeddings.requests[0]) == {kept.content, changed.content, erased.content}
            assert embeddings.requests[1:] == [[new.content]]
            vectors = store.vectors(embeddings.model)
            assert set(vectors) == {kept.id, new.id}
            assert vectors[new.id][0] == content_hash(new.content)
    finally:
        await embeddings.close()
