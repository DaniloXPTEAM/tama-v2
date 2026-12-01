"""Opt-in V2 journey: real Web bundle, Python runtime, relay and DSH transport.

The desktop task handler and the runtime model are inert fixtures. This is not
Electron, W8, the Java Runtime, C1/C2 or a remote deployment.
"""

from __future__ import annotations

import asyncio
import json
import os
import secrets
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

import httpx
import pytest

from nanomuse.cloud import CLOUD_KEY, hub_url
from nanomuse.config import Settings, save_app_settings
from nanomuse.llm import MockLLM
from nanomuse.schema import LLMResponse
from nanomuse.server import api as runtime_api
from nanomuse.server.service import MuseService
from tests.local_web_fixture import serve_loopback, until


async def _read_peer(peer: asyncio.subprocess.Process) -> dict[str, Any]:
    assert peer.stdout is not None
    line = await asyncio.wait_for(peer.stdout.readline(), timeout=10)
    assert line, "The DSH fixture closed without answering"
    return json.loads(line)


async def _ask_peer(peer: asyncio.subprocess.Process, **command: Any) -> dict[str, Any]:
    assert peer.stdin is not None
    peer.stdin.write((json.dumps(command) + "\n").encode())
    await peer.stdin.drain()
    return await _read_peer(peer)


@asynccontextmanager
async def _desktop_peer(
    module: Path, relay_base: str, key: str
) -> AsyncIterator[asyncio.subprocess.Process]:
    script = Path(__file__).with_name("fixtures") / "hub-desktop-peer.mjs"
    peer = await asyncio.create_subprocess_exec(
        "node",
        str(script),
        str(module),
        hub_url(relay_base),
        env={**os.environ, "TAMA_FIXTURE_HUB_KEY": key},
        stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE,
    )
    try:
        assert await _read_peer(peer) == {"ready": True}
        yield peer
    finally:
        assert peer.stdin is not None
        peer.stdin.close()
        try:
            await asyncio.wait_for(peer.wait(), timeout=3)
        except TimeoutError:
            peer.kill()
            await peer.wait()


async def test_console_and_desktop_transport_exchange_turns_on_local_v2_hub(
    settings: Settings, monkeypatch: pytest.MonkeyPatch
) -> None:
    static, dsh = os.environ.get("TAMA_QA_WEB_STATIC"), os.environ.get("TAMA_QA_DSH")
    if not static or not dsh:
        pytest.skip("set TAMA_QA_WEB_STATIC and TAMA_QA_DSH to the built console and DSH hub.js")
    from nanomuse_cloud.api import create_app as create_relay
    from nanomuse_cloud.config import Settings as RelaySettings
    from nanomuse_cloud.db import Database
    from nanomuse_cloud.senders import LogSender
    from nanomuse_cloud.service import Cloud
    from playwright.async_api import Route, async_playwright, expect

    static_dir, module = Path(static).resolve(), Path(dsh).resolve()
    assert (static_dir / "index.html").is_file() and module.is_file()
    monkeypatch.setattr(runtime_api, "STATIC_DIR", static_dir)
    for var in ("NO_PROXY", "no_proxy"):
        monkeypatch.setenv(var, "127.0.0.1")

    relay_settings = RelaySettings(
        database=":memory:", secret=secrets.token_hex(16), github_collect=False, geoip_enabled=False
    )
    db = Database(":memory:")
    cloud = Cloud(relay_settings, db, LogSender())
    account = db.create_account(secrets.token_hex(16), "email", "fixture", 0)["id"]
    runtime_key, _ = cloud._issue_key(account, "runtime fixture", "email")
    desktop_key, _ = cloud._issue_key(account, "desktop fixture", "email")

    async with serve_loopback(create_relay(relay_settings, cloud)) as relay:
        settings.cloud.base_url = relay
        settings.cloud.required = settings.cloud.models = settings.cloud.sync = False
        settings.hub.enabled = settings.hub.remote_control = True
        settings.hub.device_id = "runtime-fixture"
        settings.llm.api_key = "fixture-no-provider"
        settings.server.token = secrets.token_urlsafe(24)
        settings.server.update_check = settings.memory.enabled = False
        save_app_settings(settings.data_dir, {"onboarded": True})
        llm = MockLLM([LLMResponse(content="Runtime fixture reply"), LLMResponse(), LLMResponse()])
        runtime = MuseService(settings, llm=llm)
        runtime.app.vault.set(CLOUD_KEY, runtime_key)
        runtime.profile.proactivity = "off"
        runtime.set_feed_instructions(daily=False)
        async with (
            _desktop_peer(module, relay, desktop_key) as desktop,
            serve_loopback(runtime_api.create_app(settings, runtime)) as origin,
            async_playwright() as pw,
        ):
            await until(lambda: any(d["id"] == "desktop-fixture" for d in runtime.hub.others()))
            browser = await pw.chromium.launch(
                executable_path=os.environ.get("TAMA_QA_CHROMIUM"), timeout=10_000
            )
            try:
                context = await browser.new_context(locale="en-US", service_workers="block")

                async def same_origin(route: Route) -> None:
                    if route.request.url.startswith(origin + "/"):
                        assert "x-tama-token" not in route.request.headers
                        await route.continue_()
                    else:
                        await route.abort()

                await context.route("**/*", same_origin)
                page = await context.new_page()
                page.set_default_timeout(8000)
                await page.goto(f"{origin}/#token={settings.server.token}&devices")

                async def open_chat() -> str:
                    await expect(page.get_by_text("Desktop fixture", exact=True)).to_be_visible()
                    async with page.expect_response(f"{origin}/api/hub/ask") as asked:
                        await page.get_by_role("button", name="Ask", exact=True).click()
                    response = await asked.value
                    assert response.status == 200
                    await expect(page.get_by_text("on Desktop fixture", exact=True)).to_be_visible()
                    return (await response.json())["thread"]["id"]

                thread = await open_chat()
                await page.get_by_role("textbox", name="Message", exact=True).fill(
                    "fixture web prompt"
                )
                await page.get_by_role("button", name="Send", exact=True).click()
                reply = page.get_by_text("Desktop answer 1: fixture web prompt", exact=True)
                await expect(reply).to_have_count(1)
                await page.reload()
                assert await open_chat() == thread
                await expect(reply).to_have_count(1)
                assert await _ask_peer(desktop, count=True) == {"calls": 1}

                message = page.get_by_role("textbox", name="Message", exact=True)
                await message.fill("fixture wait for stop")
                await page.get_by_role("button", name="Send", exact=True).click()
                await expect(page.get_by_text("Checking a synthetic message").last).to_be_visible()
                async with page.expect_response(f"{origin}/api/threads/{thread}/stop") as stopped:
                    await page.get_by_role("button", name="Stop", exact=True).click()
                assert await (await stopped.value).json() == {"ok": True}
                await expect(page.get_by_text("Stopped.", exact=True)).to_be_visible()
                assert await _ask_peer(desktop, stopCount=True) == {"stopped": 1, "pending": 0}

                await message.fill("fixture after stop")
                await page.get_by_role("button", name="Send", exact=True).click()
                await expect(
                    page.get_by_text("Desktop answer 3: fixture after stop", exact=True)
                ).to_have_count(1)
                assert await _ask_peer(desktop, count=True) == {"calls": 3}
                await expect(
                    page.get_by_text("Desktop answer 2: fixture wait for stop", exact=True)
                ).to_have_count(0)

                first = await _ask_peer(
                    desktop, to=settings.hub.device_id, text="fixture desktop prompt"
                )
                assert first["text"] == "Runtime fixture reply"
                failed = await _ask_peer(
                    desktop, to=settings.hub.device_id, text="fixture empty followup"
                )
                assert failed["error"] == "no_answer" and "text" not in failed
                assert len(llm.calls) == 3

                async with httpx.AsyncClient(
                    base_url=origin,
                    headers={"Authorization": f"Bearer {settings.server.token}"},
                    trust_env=False,
                ) as http:
                    threads = (await http.get("/api/threads")).raise_for_status().json()
                    side = next(
                        t
                        for t in threads
                        if t.get("remote_from", {}).get("device") == "desktop-fixture"
                    )
                    log = (
                        (await http.get(f"/api/threads/{side['id']}/events"))
                        .raise_for_status()
                        .json()
                    )
                assert [
                    (e["type"], e["text"])
                    for e in log["events"]
                    if e["type"] in {"user", "assistant"}
                ] == [
                    ("user", "fixture desktop prompt"),
                    ("assistant", "Runtime fixture reply"),
                    ("user", "fixture empty followup"),
                ]
            finally:
                await browser.close()
