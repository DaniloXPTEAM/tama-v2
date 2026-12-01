"""Opt-in P17 journey against the built V2 console, not the external C1/C2 client."""

from __future__ import annotations

import asyncio
import json
import os
import re
import secrets
from pathlib import Path
from urllib.parse import urlsplit

import pytest
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from nanomuse.config import Settings, save_app_settings
from nanomuse.llm import MockLLM
from nanomuse.schema import Function, LLMResponse, ToolCall
from nanomuse.server import api as runtime_api
from nanomuse.server.service import MuseService
from nanomuse.tools.mcp_tools import MCPTool
from tests.local_web_fixture import serve_loopback, until
from tests.mcp_http_fixture import mcp_http_peer


class _CutApprovalFrame:
    """Cut the real WebSocket before the browser sees one persisted approval event."""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app
        self.armed = False
        self.dropped_id: str | None = None
        self.reply_buffered = asyncio.Event()
        self.release_reply = asyncio.Event()

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "websocket" or scope["path"] != "/ws":
            await self.app(scope, receive, send)
            return
        closed = False

        async def cut_once(message: Message) -> None:
            nonlocal closed
            if closed:
                return
            if message["type"] == "websocket.send" and message.get("text"):
                frame = json.loads(message["text"])
                event = frame.get("event") or {}
                if frame.get("kind") == "event":
                    if (
                        self.armed
                        and event.get("type") == "approval"
                        and event.get("status") == "pending"
                    ):
                        self.armed = False
                        self.dropped_id = event["id"]
                        closed = True
                        await send({"type": "websocket.close", "code": 1012})
                        return
                    if (
                        event.get("type") == "assistant"
                        and event.get("text") == "Fixture end: interrupted"
                    ):
                        # Let the browser commit the stream_end announcement before the final
                        # row arrives, like frames delivered in separate network batches.
                        self.reply_buffered.set()
                        await asyncio.wait_for(self.release_reply.wait(), 10)
            await send(message)

        await self.app(scope, receive, cut_once)


@pytest.mark.parametrize("resumable", [True, False], ids=["recover-response", "lose-response"])
async def test_p17_console_mcp_approval_survives_a_socket_cut(
    settings: Settings, monkeypatch: pytest.MonkeyPatch, resumable: bool
) -> None:
    static = os.environ.get("TAMA_QA_WEB_STATIC")
    if not static:
        pytest.skip("set TAMA_QA_WEB_STATIC to opt in with the built Web console")
    from playwright.async_api import Locator, Route, WebSocket, async_playwright, expect

    static_dir = Path(static).resolve()
    assert (static_dir / "index.html").is_file() and (static_dir / "assets").is_dir()
    monkeypatch.setattr(runtime_api, "STATIC_DIR", static_dir)
    for var in ("NO_PROXY", "no_proxy"):
        monkeypatch.setenv(var, "127.0.0.1")
    settings.server.token = secrets.token_urlsafe(24)
    settings.server.approval_timeout = 60
    settings.server.update_check = False
    settings.cloud.required = False
    settings.cloud.models = False
    settings.cloud.sync = False
    settings.cloud.base_url = ""
    settings.hub.enabled = False
    settings.memory.enabled = False
    save_app_settings(settings.data_dir, {"onboarded": True})
    name = "wire-web"
    tool_name = f"{name}__record"
    markers = ("denied", "interrupted", "revoked", "fresh")
    script: list[LLMResponse] = []
    for marker in markers:
        call = ToolCall(function=Function(name=tool_name, arguments=json.dumps({"marker": marker})))
        script.extend(
            [LLMResponse(tool_calls=[call]), LLMResponse(content=f"Fixture end: {marker}")]
        )
    service = MuseService(settings, llm=MockLLM(script))
    service.profile.proactivity = "off"
    service.set_feed_instructions(daily=False)
    cut = _CutApprovalFrame(runtime_api.create_app(settings, service))

    with mcp_http_peer(resumable=resumable) as peer:
        async with serve_loopback(cut) as origin, async_playwright() as pw:
            browser = await pw.chromium.launch(
                executable_path=os.environ.get("TAMA_QA_CHROMIUM"), timeout=10_000
            )
            try:
                context = await browser.new_context(
                    locale="en-US", reduced_motion="reduce", service_workers="block"
                )
                page = await context.new_page()
                page.set_default_timeout(8_000)
                authority = urlsplit(origin).netloc
                off_origin: list[str] = []
                sockets: list[str] = []
                hellos: list[int] = []
                sent: list[tuple[int, str]] = []
                decisions: list[tuple[int, str, bool, str]] = []
                writes: list[tuple[str, str]] = []

                async def only_fixture(route: Route) -> None:
                    url = urlsplit(route.request.url)
                    if (url.scheme, url.netloc) == ("http", authority):
                        if url.path.startswith("/api/") and route.request.method != "GET":
                            writes.append((route.request.method, url.path))
                        await route.continue_()
                    else:
                        off_origin.append(url.netloc)
                        await route.abort()

                def observe(ws: WebSocket) -> None:
                    sockets.append(ws.url)
                    index = len(sockets)

                    def received(payload: str | bytes) -> None:
                        if json.loads(payload).get("kind") == "hello":
                            hellos.append(index)

                    def outgoing(payload: str | bytes) -> None:
                        # The auth frame carries a disposable token; never record its body.
                        frame = json.loads(payload)
                        if frame.get("kind") == "send":
                            sent.append((index, frame["text"]))
                        elif frame.get("kind") == "approval":
                            decisions.append(
                                (index, frame["id"], frame["approved"], frame["scope"])
                            )

                    ws.on("framesent", outgoing)
                    ws.on("framereceived", received)

                await context.route("**/*", only_fixture)
                page.on("websocket", observe)
                await page.goto(f"{origin}/#token={settings.server.token}&connections")
                await until(lambda: hellos == [1])
                await expect(page).to_have_url(f"{origin}/#connections")
                heading = page.get_by_role("button", name=re.compile(r"^MCP servers\b"))
                card = page.locator("section").filter(has=heading)
                row = card.get_by_role("listitem").filter(has_text=name)
                add = card.get_by_role("button", name="Add a server", exact=True)
                allow = page.get_by_role("button", name="Allow once", exact=True)
                chips = page.get_by_role("button", name=re.compile(rf"^mcp:{name}\.record\("))

                async def add_peer() -> None:
                    await add.click()
                    await card.get_by_label("Name", exact=True).fill(name)
                    await card.get_by_label("or URL", exact=True).fill(peer.url)
                    await card.get_by_role("button", name="sensitive", exact=True).click()
                    await card.get_by_role("button", name="Connect", exact=True).click()
                    await expect(row).to_contain_text(peer.url)
                    await expect(heading).to_contain_text("1 of 1 connected")
                    # Bound the no-cursor case on MCP 1.x, without replacing its transport.
                    tool = service.app.tools.get(tool_name)
                    assert isinstance(tool, MCPTool)
                    tool.call_timeout_s = 3

                async def remove_peer() -> None:
                    await row.get_by_role("button", name="Remove", exact=True).click()
                    await expect(row).to_have_count(0)
                    await expect(add).to_be_visible()

                async def tab(value: str) -> None:
                    await page.evaluate("tab => { window.location.hash = tab; }", value)

                async def prompt(marker: str) -> None:
                    await page.get_by_role("textbox", name="Message", exact=True).fill(marker)
                    await page.get_by_role("button", name="Send", exact=True).click()

                async def tool_output(chip: Locator, contains: str) -> None:
                    await chip.click()
                    output = chip.locator("pre")
                    await expect(output).to_be_visible()
                    await expect(output).to_contain_text(contains)
                    await chip.click()

                async def tool_result(marker: str, contains: str, count: int) -> None:
                    reply = f"Fixture end: {marker}"
                    # Count the Markdown bubble, not the separate screen-reader announcement.
                    await expect(
                        page.get_by_text(reply, exact=True).and_(page.locator("p"))
                    ).to_have_count(1)
                    matches = [
                        event
                        for event in service.threads["main"].timeline.events
                        if event.get("type") == "assistant" and event.get("text") == reply
                    ]
                    assert len(matches) == 1
                    await expect(chips).to_have_count(count)
                    await tool_output(chips.nth(count - 1), contains)

                await heading.click()
                await add_peer()
                expected = [("initialize", "session-1", ""), ("tools/list", "session-1", "")]
                await tab("chat")
                await prompt("denied")
                await expect(allow).to_have_count(1)
                assert peer.journal == expected
                await page.get_by_role("button", name="Deny", exact=True).click()
                await tool_result("denied", "Sentinel blocked", 1)
                assert peer.journal == expected

                cut.armed = True
                await prompt("interrupted")
                await until(lambda: hellos == [1, 2])
                assert cut.dropped_id in service.ui.pending_approvals
                assert peer.journal == expected
                # Reconnect in the same document. The new socket never received this card
                # as a live event, so the console must recover it from the active timeline.
                await expect(allow).to_have_count(1)
                await allow.click()
                await asyncio.wait_for(cut.reply_buffered.wait(), 8)
                try:
                    await expect(
                        page.get_by_role("status").filter(has_text="Fixture end: interrupted")
                    ).to_have_count(1)
                finally:
                    cut.release_reply.set()
                interrupted_result = "recorded: interrupted" if resumable else "outcome is unknown"
                await tool_result("interrupted", interrupted_result, 2)
                assert decisions[-1] == (2, cut.dropped_id, True, "once")
                expected += [
                    ("tools/call", "session-1", "interrupted"),
                    ("effect", "session-1", "interrupted"),
                    ("cut", "session-1", "interrupted"),
                ]
                if resumable:
                    expected.append(("GET resume", "session-1", "session-1-cursor"))
                assert peer.journal == expected

                await prompt("revoked")
                await expect(allow).to_have_count(1)
                assert peer.journal == expected
                await tab("connections")
                await heading.click()
                await remove_peer()
                expected.append(("DELETE", "session-1", ""))
                await add_peer()
                expected += [("initialize", "session-2", ""), ("tools/list", "session-2", "")]
                assert peer.journal == expected
                await tab("chat")
                await expect(allow).to_have_count(1)
                await allow.click()
                await tool_result("revoked", "not connected", 3)
                assert peer.journal == expected

                await prompt("fresh")
                await expect(allow).to_have_count(1)
                assert peer.journal == expected
                await allow.click()
                await tool_result("fresh", "recorded: fresh", 4)
                await tab("connections")
                await heading.click()
                await remove_peer()
                expected += [
                    ("tools/call", "session-2", "fresh"),
                    ("effect", "session-2", "fresh"),
                    ("DELETE", "session-2", ""),
                ]
                assert peer.journal == expected
                assert not peer.sessions

                await tab("chat")
                await page.reload()
                await until(lambda: hellos == [1, 2, 3])
                await expect(chips).to_have_count(4)
                for i, result in enumerate(
                    ("Sentinel blocked", interrupted_result, "not connected", "recorded: fresh")
                ):
                    await tool_output(chips.nth(i), result)
                await expect(allow).to_have_count(0)
                assert peer.journal == expected
                assert not off_origin
                assert sockets == [f"ws://{authority}/ws"] * 3
                assert (
                    writes
                    == [
                        ("POST", "/api/connections/mcp"),
                        ("DELETE", f"/api/connections/mcp/{name}"),
                    ]
                    * 2
                )
                assert sent == [(1, "denied"), (1, "interrupted"), (2, "revoked"), (2, "fresh")]
                assert [(index, accepted, scope) for index, _, accepted, scope in decisions] == [
                    (1, False, "once"),
                    (2, True, "once"),
                    (2, True, "once"),
                    (2, True, "once"),
                ]
                assert len({key for _, key, _, _ in decisions}) == 4
                print(f"WEB_CHROMIUM={browser.version} MCP_RESPONSE_RESUMABLE={int(resumable)}")
            finally:
                await browser.close()
