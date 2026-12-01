"""Playwright host downloads, with synthetic files and no external origin or model."""

from __future__ import annotations

import asyncio
from collections.abc import Awaitable, Callable
from contextlib import suppress
from pathlib import Path
from typing import Any
from urllib.parse import quote

import pytest
from fastapi.testclient import TestClient

from nanomuse.config import Settings
from nanomuse.llm import MockLLM
from nanomuse.schema import LLMResponse
from nanomuse.server import webui
from nanomuse.server.api import create_app
from nanomuse.tools import browser as browser_module
from nanomuse.tools.browser import Browser
from nanomuse.tools.browser_backends import BrowserDownloadError, PlaywrightBackend
from nanomuse.workspace_files import WorkspaceFiles
from tests.test_attachments import events_of, png_bytes, wait_for
from tests.test_browser_capture import browser_call, ensure_chromium, skip_if_chromium_not_installed
from tests.test_workspace_files import TOKEN, local_service, signed_link

ORIGIN = "https://download.example"
DOCUMENT = ORIGIN + "/inspection"
ATTACHMENT = ORIGIN + "/picture.png"
SECOND_ATTACHMENT = ORIGIN + "/other-picture.png"
MISSING = ORIGIN + "/missing"
REDIRECT = ORIGIN + "/old-link"
BODY = png_bytes(44, 32, "blue")
SECOND_BODY = png_bytes(33, 22, "green")
NAME = "inspection.png"


class OfferedFile:
    suggested_filename = "sample.bin"

    def __init__(self) -> None:
        self.finished = asyncio.Event()
        self.cancelled = self.deleted = False

    async def save_as(self, destination: str) -> None:
        Path(destination).write_bytes(b"synthetic download")
        self.finished.set()

    async def cancel(self) -> None:
        self.cancelled = True

    async def delete(self) -> None:
        self.deleted = True
        self.finished.set()


async def test_unsolicited_download_does_not_replace_a_workspace_file(tmp_path: Path) -> None:
    existing = tmp_path / "downloads" / "sample.bin"
    existing.parent.mkdir()
    existing.write_bytes(b"the person's existing document")
    backend = PlaywrightBackend(tmp_path / "browser-profile")
    download = OfferedFile()
    backend._on_download(download)
    await asyncio.wait_for(download.finished.wait(), 3)
    assert existing.read_bytes() == b"the person's existing document"
    assert download.cancelled and download.deleted
    assert list(existing.parent.iterdir()) == [existing]


class DownloadFixtureBackend(PlaywrightBackend):
    """Use real Chromium with a wholly intercepted test origin and a stage barrier."""

    def __init__(self, profile_dir: Path, hold_staging: bool = False):
        super().__init__(profile_dir, timeout_ms=5_000)
        self.fixture_context: Any = None
        self.hold_staging = hold_staging
        self.staged = asyncio.Event()
        self.release = asyncio.Event()
        self.requests: list[str] = []

    async def set_url_guard(self, guard: Callable[[str], Awaitable[bool]]) -> None:
        await self.ensure()
        await super().set_url_guard(guard)
        if self.fixture_context is not self._context:
            self.fixture_context = self._context
            await self._context.route("**/*", self.route)

    async def route(self, route: Any) -> None:
        url = route.request.url
        self.requests.append(url)
        # This transport can only return test data and applies the ordinary URL guard too.
        if (
            not url.startswith(ORIGIN + "/")
            or self._url_guard is None
            or not await self._url_guard(url)
        ):
            await route.abort()
            return
        if url == DOCUMENT:
            await route.fulfill(content_type="text/html", body="<h1>Inspection notes</h1>")
        elif url == REDIRECT:
            await route.fulfill(status=302, headers={"location": ATTACHMENT})
        elif url in (ATTACHMENT, SECOND_ATTACHMENT, MISSING):
            cookie = await route.request.header_value("cookie")
            status = (
                404 if url == MISSING else (200 if cookie == "fixture-mode=inspection" else 403)
            )
            await route.fulfill(
                status=status,
                headers={
                    "content-type": "image/png",
                    "content-disposition": f'attachment; filename="{NAME}"',
                },
                body=SECOND_BODY if url == SECOND_ATTACHMENT else BODY,
            )
        else:
            await route.abort()

    async def download_to(self, url: str, staging: Path, max_bytes: int) -> str:
        name = await super().download_to(url, staging, max_bytes)
        self.staged.set()
        if self.hold_staging:
            await self.release.wait()
        return name

    async def open_fixture(self) -> None:
        await ensure_chromium(self)
        await self._context.add_cookies(
            [
                {"name": "fixture-mode", "value": "inspection", "url": ORIGIN},
            ]
        )


@pytest.fixture(autouse=True)
def local_origin(monkeypatch: pytest.MonkeyPatch) -> None:
    guard = browser_module._is_private_host
    monkeypatch.setattr(
        browser_module,
        "_is_private_host",
        lambda host: False if host == "download.example" else guard(host),
    )


async def test_two_real_downloads_keep_existing_files_and_the_open_document(tmp_path: Path) -> None:
    old = tmp_path / "downloads" / NAME
    old.parent.mkdir()
    old.write_bytes(b"existing note")
    backend = DownloadFixtureBackend(tmp_path / "browser-profile")
    tool = Browser(workspace=tmp_path, backend_factory=lambda: backend)
    try:
        await backend.open_fixture()
        assert (await tool.execute(action="navigate", url=DOCUMENT)).ok
        doc = backend.document_response
        for link in (ATTACHMENT, "https://DOWNLOAD.EXAMPLE:443/picture.png#about"):
            saved = await tool.execute(action="download", url=link)
            assert saved.ok, saved.error
            [rel] = saved.artifact_paths
            assert rel.startswith("downloads/browser-") and rel.endswith(f"/{NAME}")
            assert (tmp_path / rel).read_bytes() == BODY
            assert backend.document_response is doc and await backend.url() == DOCUMENT
            assert len(backend._context.pages) == 1
        paths = sorted(
            p.relative_to(tmp_path).as_posix() for p in (tmp_path / "downloads").rglob(NAME)
        )
        assert len(paths) == 3
        assert old.read_bytes() == b"existing note"
        assert backend.requests.count(ATTACHMENT) == 2
        assert not list((tmp_path / "downloads").glob(".browser-*"))
    finally:
        await backend.close()


async def test_bad_or_oversized_binary_response_is_not_published(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    backend = DownloadFixtureBackend(tmp_path / "browser-profile")
    tool = Browser(workspace=tmp_path, backend_factory=lambda: backend)
    try:
        await backend.open_fixture()
        for url, reason in [
            (MISSING, "HTTP 404"),
            (DOCUMENT, "not a download"),
            (REDIRECT, "direct"),
        ]:
            result = await tool.execute(action="download", url=url)
            assert not result.ok and not result.artifact_paths, url
            assert reason in (result.error or ""), result.error
        monkeypatch.setattr(browser_module, "DOWNLOAD_MAX_BYTES", 1)
        result = await tool.execute(action="download", url=ATTACHMENT)
        assert not result.ok and not result.artifact_paths
        assert "workspace limit" in (result.error or "")
        assert list((tmp_path / "downloads").iterdir()) == []
        assert len(backend._context.pages) == 1
    finally:
        await backend.close()


@pytest.mark.parametrize(
    "ending", ["complete", "cancel", "timeout", "redirect", "disconnect", "close"]
)
async def test_native_download_event_precedes_a_completed_file(tmp_path: Path, ending: str) -> None:
    """Only this backend-level fixture permits its own loopback origin, never the tool."""
    pytest.importorskip("playwright.async_api")
    data = b"P18-fixture\0" * 8192
    release = asyncio.Event()
    server_finished = asyncio.Event()
    offered = asyncio.Event()
    requests: list[bytes] = []

    async def serve(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            head = await reader.readuntil(b"\r\n\r\n")
            requests.append(head.split(b" ", 2)[1])
            if ending == "redirect":
                writer.write(
                    b"HTTP/1.1 302 Found\r\nLocation: /other.bin\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                )
                await writer.drain()
                return
            headers = (
                "HTTP/1.1 200 OK\r\nConnection: close\r\n"
                "Content-Type: application/octet-stream\r\n"
                "Content-Disposition: attachment; filename=fixture.bin\r\n"
                f"Content-Length: {len(data)}\r\n\r\n"
            )
            writer.write(headers.encode() + data[:8192])
            await writer.drain()
            await release.wait()
            if ending != "disconnect":
                writer.write(data[8192:])
                await writer.drain()
        except (OSError, asyncio.IncompleteReadError):
            pass  # cancellation closes the fixture connection before the tail
        finally:
            writer.close()
            with suppress(OSError):
                await writer.wait_closed()
            server_finished.set()

    backend = PlaywrightBackend(tmp_path / "profile", timeout_ms=5_000)
    try:
        with skip_if_chromium_not_installed():
            await ensure_chromium(backend)
        server = await asyncio.start_server(serve, "127.0.0.1", 0)
        async with server:
            url = f"http://127.0.0.1:{server.sockets[0].getsockname()[1]}/fixture.bin"

            async def exact_fixture_only(pending: str) -> bool:
                return pending in (url, url.replace("/fixture.bin", "/other.bin"))

            await backend.set_url_guard(exact_fixture_only)

            def watch(page: Any) -> None:
                page.on("download", lambda _: offered.set())

            backend._context.on("page", watch)
            if ending == "timeout":
                backend.timeout_ms = 2_000
            staging = tmp_path / "pending.bin"
            request = asyncio.create_task(backend.download_to(url, staging, len(data)))
            try:
                if ending == "redirect":
                    with pytest.raises(BrowserDownloadError, match="redirect"):
                        await request
                    assert requests == [b"/fixture.bin"] and not staging.exists()
                    return
                await asyncio.wait_for(offered.wait(), 4)
                assert not request.done() and not staging.exists()
                if ending == "complete":
                    release.set()
                    assert await request == "fixture.bin"
                    assert staging.read_bytes() == data
                elif ending == "cancel":
                    request.cancel()
                    with pytest.raises(asyncio.CancelledError):
                        await request
                    assert not staging.exists()
                elif ending == "timeout":
                    with pytest.raises(BrowserDownloadError, match="timed out"):
                        await request
                    assert not staging.exists()
                else:
                    if ending == "close":
                        await backend.close()
                    else:
                        release.set()
                    with pytest.raises(BrowserDownloadError, match="could not complete"):
                        await request
                    assert not staging.exists()
                if ending == "close":
                    assert not backend.open
                else:
                    assert len(backend._context.pages) == 1
            finally:
                release.set()
                if not request.done():
                    request.cancel()
                await asyncio.gather(request, return_exceptions=True)
                await asyncio.wait_for(server_finished.wait(), 5)
    finally:
        await backend.close()


async def test_refusal_at_url_or_destination_preflight_never_opens_the_browser(
    tmp_path: Path,
) -> None:
    blocked = tmp_path / "downloads"
    blocked.mkdir()
    backend = PlaywrightBackend(tmp_path / "browser-profile")
    files = WorkspaceFiles(tmp_path, (blocked,))
    tool = Browser(workspace=tmp_path, backend_factory=lambda: backend, download_files=files)
    for url in ("https://localhost/picture.png", "file:///sample.png", ATTACHMENT):
        result = await tool.execute(action="download", url=url)
        assert not result.ok and not result.artifact_paths
        assert not backend.open
        assert not backend.profile_dir.exists()
    assert list(blocked.iterdir()) == []


@pytest.mark.parametrize("decision", ["deny", "save", "stop", "parallel"])
def test_runtime_download_only_publishes_completed_files_in_the_requesting_chats(
    settings: Settings, decision: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    pytest.importorskip("playwright.async_api")
    settings.browser.enabled = True
    settings.browser.backend = "playwright"
    settings.sentinel.mode = "auto"
    settings.sentinel.always_allow_tools = ["browser"]
    turns = [browser_call("download", ATTACHMENT)]
    if decision == "parallel":
        turns.append(browser_call("download", SECOND_ATTACHMENT))
    turns += [LLMResponse(content="The fixture turn ended.")] * len(turns)
    service = local_service(settings, llm=MockLLM(turns))
    service.connections.set_onboarded(True)
    workspace = settings.agent.workspace
    backend = DownloadFixtureBackend(workspace / "browser-profile", hold_staging=True)
    auth = {"Authorization": f"Bearer {TOKEN}"}
    monkeypatch.setattr(webui, "_SCAN_CAP", 0)

    with TestClient(create_app(settings, service), headers=auth) as client:
        assert client.portal is not None and service.browser is not None
        service.browser.backend_factory = lambda: backend
        try:
            with skip_if_chromium_not_installed():
                client.portal.call(backend.open_fixture)
            thread = client.post("/api/threads", json={"title": "Download fixture"}).json()["id"]
            send = client.post(
                f"/api/threads/{thread}/send", json={"text": "Download the fixture."}
            )
            assert send.status_code == 200
            pending = wait_for(
                lambda: [
                    e for e in events_of(client, thread, "approval") if e["status"] == "pending"
                ]
            )[0]
            assert pending["args"]["action"] == "download" and pending["grant_options"] == ["once"]
            assert backend.requests == [] and not (workspace / "downloads").exists()
            assert (
                client.post(
                    f"/api/approvals/{pending['id']}",
                    json={"approved": decision != "deny", "scope": "once"},
                ).status_code
                == 200
            )
            if decision == "deny":
                wait_for(lambda: events_of(client, thread, "assistant"))
                assert not (workspace / "downloads").exists() and backend.requests == []
                assert events_of(client, thread, "artifact") == []
                return

            wait_for(backend.staged.is_set)
            assert client.get("/api/files").json() == []
            assert events_of(client, thread, "artifact") == []
            (workspace / "ordinary-note.txt").write_text("A separate edit", encoding="utf-8")
            if decision == "stop":
                assert client.post(f"/api/threads/{thread}/stop").json() == {"ok": True}
                wait_for(lambda: not service.threads[thread].busy)
                assert events_of(client, thread, "artifact") == []
                assert list((workspace / "downloads").iterdir()) == []
                return

            if decision == "parallel":
                assert (
                    client.post(
                        "/api/threads/main/send", json={"text": "Download the other fixture."}
                    ).status_code
                    == 200
                )
                [other_approval] = wait_for(lambda: events_of(client, "main", "approval"))
                assert other_approval["args"]["url"] == SECOND_ATTACHMENT
                assert (
                    client.post(
                        f"/api/approvals/{other_approval['id']}",
                        json={"approved": True, "scope": "once"},
                    ).status_code
                    == 200
                )
                assert backend.requests == [ATTACHMENT]  # the shared browser serializes calls
                assert events_of(client, "main", "artifact") == []
                assert events_of(client, thread, "artifact") == []

            client.portal.call(backend.release.set)
            wait_for(lambda: events_of(client, thread, "assistant"))
            [artifact] = events_of(client, thread, "artifact")
            assert artifact["thread"] == thread
            rel = artifact["path"]
            if decision == "parallel":
                wait_for(lambda: events_of(client, "main", "assistant"))
                [other_artifact] = events_of(client, "main", "artifact")
                assert other_artifact["path"] != rel
                assert other_artifact["name"] == artifact["name"] == NAME
                assert (workspace / other_artifact["path"]).read_bytes() == SECOND_BODY
                assert (workspace / rel).read_bytes() == BODY
                assert len(client.get("/api/files").json()) == 3
                return

            assert events_of(client, "main", "artifact") == []
            assert (workspace / rel).read_bytes() == BODY
            assert client.get(f"/api/files/{quote(rel)}?download=1").content == BODY
            assert sorted(f["path"] for f in client.get("/api/files").json()) == [
                rel,
                "ordinary-note.txt",
            ]
            del client.headers["Authorization"]
            assert client.get(f"/api/files/{quote(rel)}").status_code == 401
            reply = client.get(signed_link(rel, download=True))
            assert reply.status_code == 200 and reply.content == BODY
        finally:
            client.portal.call(backend.close)

    with TestClient(create_app(settings, local_service(settings)), headers=auth) as reopened:
        assert [e["id"] for e in events_of(reopened, thread, "artifact")] == [artifact["id"]]
        assert reopened.get(f"/api/files/{quote(rel)}").content == BODY
