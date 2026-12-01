"""Host Chromium, with synthetic documents and no origin server or model provider."""

from __future__ import annotations

import asyncio
import json
from collections.abc import AsyncIterator, Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any

import pytest
import pytest_asyncio
from fastapi.testclient import TestClient

from nanomuse.agent.holds import Holds
from nanomuse.config import Settings
from nanomuse.llm import MockLLM
from nanomuse.schema import Function, LLMResponse, Message, Role, ToolCall, ToolResult
from nanomuse.server import webui
from nanomuse.server.api import create_app
from nanomuse.server.events import EventBus, Timeline
from nanomuse.server.service import MuseService
from nanomuse.tools.browser import CAPTURE_MAX_CHARS, Browser
from nanomuse.tools.browser_backends import PlaywrightBackend
from nanomuse.workspace_files import WorkspaceFiles

SOURCE = "https://capture.example/inspection"
MISSING = "https://capture.example/missing"
EMPTY = "https://capture.example/empty"
LONG = "https://capture.example/long"
MARKER = "Inspeção concluída: 7 caixas."
ERROR_BODY = "This is the missing-page body, not the inspection."


async def serve_fixture(route: Any) -> None:
    """Small HTML documents fulfilled by Chromium's test transport, without network."""
    if route.request.url == SOURCE:
        await route.fulfill(
            status=200,
            content_type="text/html; charset=utf-8",
            body=f"<h1>Relatório</h1><p>{MARKER}</p><p hidden>Hidden note</p>",
        )
    elif route.request.url == MISSING:
        await route.fulfill(status=404, content_type="text/html", body=f"<p>{ERROR_BODY}</p>")
    elif route.request.url == EMPTY:
        await route.fulfill(status=200, content_type="text/html", body="<p hidden>Hidden</p>")
    elif route.request.url == LONG:
        body = "🧪" * (CAPTURE_MAX_CHARS + 1)
        await route.fulfill(
            status=200, content_type="text/html; charset=utf-8", body=f"<pre>{body}</pre>"
        )
    else:
        await route.abort()


class FixtureBackend(PlaywrightBackend):
    """Use exactly the production browser and substitute only its network transport."""

    async def ensure(self) -> None:
        opening = not self.open
        await super().ensure()
        if opening:
            await self._page.route("**/*", serve_fixture)


class ChromiumNotInstalled(RuntimeError):
    pass


async def ensure_chromium(backend: PlaywrightBackend) -> None:
    try:
        from playwright.async_api import Error
    except ImportError as exc:
        raise ChromiumNotInstalled("install Playwright to run this browser test") from exc
    try:
        await backend.ensure()
    except Error as exc:
        if "Executable doesn't exist" in str(exc):
            raise ChromiumNotInstalled(
                "install the Playwright Chromium to run this browser test"
            ) from exc
        raise


@contextmanager
def skip_if_chromium_not_installed() -> Iterator[None]:
    # pytest.skip raises BaseException. Translate it in the calling thread, not
    # inside the TestClient portal, so lifespan shutdown and browser cleanup run.
    try:
        yield
    except ChromiumNotInstalled as exc:
        pytest.skip(str(exc))


@pytest_asyncio.fixture
async def browser(tmp_path: Path) -> AsyncIterator[Browser]:
    backend = FixtureBackend(tmp_path / "browser-profile", timeout_ms=4_000)
    tool = Browser(workspace=tmp_path, backend_factory=lambda: backend)
    try:
        with skip_if_chromium_not_installed():
            await ensure_chromium(backend)
        yield tool
    finally:
        await backend.close()


async def test_real_navigation_does_not_report_404_as_document(browser: Browser) -> None:
    opened = await browser.execute(action="navigate", url=SOURCE)
    assert opened.ok and MARKER in opened.output
    missing = await browser.execute(action="navigate", url=MISSING)
    assert not missing.ok and "HTTP 404" in (missing.error or "")
    assert ERROR_BODY not in missing.output
    assert not (await browser.execute(action="extract")).ok
    # The old success and the failed page must both be ineligible for capture.
    for url in (SOURCE, MISSING):
        capture = await browser.execute(action="capture_text", url=url)
        assert not capture.ok and not capture.artifact_paths
    assert not list(browser.workspace.glob("web-capture-*.txt"))


async def test_real_capture_saves_the_verified_visible_text(browser: Browser) -> None:
    assert (await browser.execute(action="navigate", url=SOURCE)).ok
    backend = browser.backend
    assert isinstance(backend, PlaywrightBackend)
    requests: list[str] = []

    def record_navigation(request: Any) -> None:
        if request.is_navigation_request():
            requests.append(request.url)

    backend._page.on("request", record_navigation)
    result = await browser.execute(action="capture_text", url=SOURCE)
    assert result.ok, result.error
    paths = list(browser.workspace.glob("web-capture-*.txt"))
    assert len(paths) == 1
    assert [paths[0].name] == result.artifact_paths
    assert paths[0].name in result.output and MARKER not in result.for_model()
    expected = f"Relatório\n\n{MARKER}\n".encode()
    assert paths[0].read_bytes() == expected
    second = await browser.execute(action="capture_text", url=SOURCE, path="other.txt")
    assert second.ok and second.artifact_paths != result.artifact_paths
    assert not (browser.workspace / "other.txt").exists()
    assert (browser.workspace / second.artifact_paths[0]).read_bytes() == expected
    assert paths[0].read_bytes() == expected
    assert requests == []


async def test_capture_rechecks_document_and_chat(browser: Browser) -> None:
    thread = "first"
    browser.holds = Holds(thread_of=lambda: thread)
    assert (await browser.execute(action="navigate", url=SOURCE)).ok
    wrong_url = await browser.execute(action="capture_text", url=MISSING)
    assert not wrong_url.ok and "does not match" in (wrong_url.error or "")
    thread = "second"
    wrong_chat = await browser.execute(action="capture_text", url=SOURCE)
    assert not wrong_chat.ok and "in this chat" in (wrong_chat.error or "")
    thread = "first"
    backend = browser.backend
    assert isinstance(backend, PlaywrightBackend)
    # Even a new document at the very same URL cannot inherit the old confirmation.
    await backend._page.reload(wait_until="domcontentloaded")
    reloaded = await browser.execute(action="capture_text", url=SOURCE)
    assert not reloaded.ok and not reloaded.artifact_paths
    assert not list(browser.workspace.glob("web-capture-*.txt"))


async def test_capture_waits_for_the_person_then_checks_the_page(browser: Browser) -> None:
    holds = Holds()
    browser.holds = holds
    assert (await browser.execute(action="navigate", url=SOURCE)).ok
    hold = holds.open("main", "browser")
    pending = asyncio.create_task(browser.execute(action="capture_text", url=SOURCE))
    try:
        await asyncio.sleep(0)
        assert not pending.done()
        assert not list(browser.workspace.glob("web-capture-*.txt"))
        await browser.user_action("navigate", thread="main", url=MISSING)
    finally:
        holds.done(hold.id)
        result = await asyncio.wait_for(pending, 3)
    assert not result.ok and not result.artifact_paths
    assert not list(browser.workspace.glob("web-capture-*.txt"))


async def test_capture_leaves_blank_pages_alone_and_marks_the_unicode_limit(
    browser: Browser,
) -> None:
    assert (await browser.execute(action="navigate", url=EMPTY)).ok
    empty = await browser.execute(action="capture_text", url=EMPTY)
    assert not empty.ok and "no visible text" in (empty.error or "")
    assert not list(browser.workspace.glob("web-capture-*.txt"))
    assert (await browser.execute(action="navigate", url=LONG)).ok
    saved = await browser.execute(action="capture_text", url=LONG)
    assert saved.ok and "truncated" in saved.output
    body = (browser.workspace / saved.artifact_paths[0]).read_text(encoding="utf-8")
    assert body.splitlines()[0] == "🧪" * CAPTURE_MAX_CHARS
    assert body.endswith(f"[Page text truncated at {CAPTURE_MAX_CHARS} characters.]\n")


async def test_capture_never_opens_a_device_browser(tmp_path: Path) -> None:
    tool = Browser(workspace=tmp_path, backend_mode="device")
    result = await tool.execute(action="capture_text", url=SOURCE)
    assert not result.ok and "Playwright" in (result.error or "")
    assert tool.backend is None


def browser_call(action: str, url: str) -> LLMResponse:
    args = json.dumps({"action": action, "url": url})
    return LLMResponse(tool_calls=[ToolCall(function=Function(name="browser", arguments=args))])


def capture_after_navigation(messages: list[Message]) -> LLMResponse:
    observed = messages[-1]
    assert observed.role == Role.TOOL
    assert MARKER in observed.content and observed.content.startswith(f"URL: {SOURCE}\n")
    return browser_call("capture_text", SOURCE)


@pytest.mark.parametrize("action", ["capture_text", "download"])
def test_browser_result_announces_only_the_completed_file_in_its_chat(
    tmp_path: Path, action: str
) -> None:
    ws = tmp_path / "workspace"
    ws.mkdir()
    outside = tmp_path / "outside.txt"
    outside.touch()
    hidden = ws / "browser-profile"
    hidden.mkdir()
    (hidden / "prefs.txt").touch()
    timelines = {t: Timeline(t, tmp_path / f"{t}.json") for t in ("main", "capture")}
    ui = webui.WebUI(EventBus(), timelines.__getitem__, workspace_files=WorkspaceFiles(ws))
    other = ToolCall(function=Function(name="shell", arguments="{}"))
    ui.on_tool_call(other, "Write another note")  # snapshot before capture has started
    token = webui.current_thread.set("capture")
    try:
        call = browser_call(action, SOURCE).tool_calls[0]
        ui.on_tool_call(call, "Save a browser file")
        assert "capture" not in ui._ws_before
        (ws / "capture.txt").touch()
        (ws / "other.txt").touch()
        ui.on_tool_result(
            call,
            ToolResult(
                artifact_paths=[
                    "capture.txt",
                    "../outside.txt",
                    str(outside),
                    "browser-profile/prefs.txt",
                    "missing.txt",
                ]
            ),
        )
    finally:
        webui.current_thread.reset(token)
    ui.on_tool_result(other, ToolResult())
    assert [e["path"] for e in timelines["capture"].events if e["type"] == "artifact"] == [
        "capture.txt"
    ]
    assert [e["path"] for e in timelines["main"].events if e["type"] == "artifact"] == ["other.txt"]


@pytest.mark.parametrize("approved", [False, True], ids=["deny", "allow-once"])
def test_capture_in_runtime_requires_separate_approval_and_serves_the_artifact(
    settings: Settings, approved: bool, monkeypatch: pytest.MonkeyPatch
) -> None:
    pytest.importorskip("playwright.async_api")
    # Even when the browser was pre-authorized for navigation, saving needs its own decision.
    settings.browser.enabled = True
    settings.browser.backend = "playwright"
    settings.sentinel.mode = "auto"
    settings.sentinel.always_allow_tools = ["browser"]
    settings.server.token = "test-token"
    settings.cloud.required = settings.cloud.models = settings.cloud.sync = False
    settings.hub.enabled = settings.server.update_check = False
    backend = FixtureBackend(settings.agent.workspace / "browser-profile", timeout_ms=4_000)
    llm = MockLLM(
        [
            browser_call("navigate", SOURCE),
            capture_after_navigation,
            LLMResponse(content="Finished."),
        ]
    )
    service = MuseService(settings, llm=llm)
    service.set_feed_instructions(daily=False)
    service.connections.set_onboarded(True)
    from tests.test_attachments import events_of, wait_for

    with TestClient(create_app(settings, service)) as client:
        assert service.browser is not None
        # Check executability in the same loop the real service will use.
        assert client.portal is not None
        try:
            with skip_if_chromium_not_installed():
                client.portal.call(ensure_chromium, backend)
        except BaseException:
            client.portal.call(backend.close)
            raise
        service.browser.backend_factory = lambda: backend
        client.headers["Authorization"] = "Bearer test-token"
        # The explicit artifact path should work even when the legacy diff is over its cap.
        monkeypatch.setattr(webui, "_SCAN_CAP", 0)
        unrelated = settings.agent.workspace / "ordinary-note.txt"
        unrelated.write_text("Not part of the capture", encoding="utf-8")
        assert (
            client.post(
                "/api/threads/main/send", json={"text": "Save that inspection."}
            ).status_code
            == 200
        )
        pending = wait_for(
            lambda: [e for e in events_of(client, kind="approval") if e["status"] == "pending"]
        )[0]
        assert pending["args"]["action"] == "capture_text" and pending["grant_options"] == ["once"]
        assert not list(settings.agent.workspace.glob("web-capture-*.txt"))
        assert events_of(client, kind="artifact") == []
        assert (
            client.post(
                f"/api/approvals/{pending['id']}", json={"approved": approved, "scope": "once"}
            ).status_code
            == 200
        )
        wait_for(lambda: events_of(client, kind="assistant"))
        artifacts = events_of(client, kind="artifact")
        if not approved:
            assert artifacts == []
            assert not list(settings.agent.workspace.glob("web-capture-*.txt"))
            return
        assert len(artifacts) == 1 and artifacts[0]["thread"] == "main"
        path = artifacts[0]["path"]
        assert path.startswith("web-capture-") and path.endswith(".txt")
        contents = client.get(f"/api/files/{path}?download=1")
        assert contents.status_code == 200
        assert contents.content == f"Relatório\n\n{MARKER}\n".encode()
        assert TestClient(client.app).get(f"/api/files/{path}").status_code == 401

    # Reopen the actual local store with a new service, not just a fresh browser view.
    with TestClient(create_app(settings, MuseService(settings, llm=MockLLM()))) as reopened:
        reopened.headers["Authorization"] = "Bearer test-token"
        assert [e["id"] for e in events_of(reopened, kind="artifact")] == [artifacts[0]["id"]]
        assert reopened.get(f"/api/files/{path}").content == contents.content
