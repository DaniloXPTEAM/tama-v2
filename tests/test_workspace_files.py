"""The Library and the other Web file surfaces agree about workspace scope."""

from __future__ import annotations

import json
import os
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from urllib.parse import quote

import pytest
from fastapi.testclient import TestClient

from nanomuse.config import Settings
from nanomuse.llm import MockLLM
from nanomuse.schema import Function, ToolCall, ToolResult
from nanomuse.server import tickets, webui
from nanomuse.server.api import create_app
from nanomuse.server.events import EventBus, Timeline
from nanomuse.server.service import MuseService
from nanomuse.workspace_files import WorkspaceFiles
from tests.test_attachments import make_pdf

TOKEN = "fixture-token"
EXAMPLE = b"synthetic workspace note\n"


def put(root: Path, rel: str, data: bytes = EXAMPLE) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


def local_service(settings: Settings, llm: MockLLM | None = None) -> MuseService:
    settings.server.token = TOKEN
    settings.hub.enabled = settings.cloud.required = settings.cloud.models = False
    settings.cloud.sync = settings.server.update_check = False
    service = MuseService(settings, llm=llm or MockLLM())
    service.set_feed_instructions(daily=False)
    return service


def signed_link(rel: str, *, download: bool = False) -> str:
    path = f"/api/files/{rel}"
    exp = tickets.expiry()
    sig = tickets.sign(TOKEN, path, exp)
    return f"{quote(path)}?exp={exp}&sig={sig}&download={int(download)}"


def test_library_lists_documents_not_runtime_folders(settings: Settings) -> None:
    ws = settings.agent.workspace
    settings.data_dir = ws / "runtime-data"
    visible = ["downloads/Revisão #1.txt", "web-capture-fixture.txt", "reports/relatório.pdf"]
    excluded = [
        "browser-profile/Default/note.pdf",
        "runtime-data/note.pdf",
        ".scratch/note.pdf",
        "examples/node_modules/note.pdf",
        "examples/venv/note.pdf",
        "examples/__pycache__/note.pdf",
        "reports/.draft.pdf",
    ]
    pdf = make_pdf("Synthetic page for the library")
    for rel in visible + excluded:
        put(ws, rel, pdf if rel.endswith(".pdf") else EXAMPLE)
    service = local_service(settings)
    app = create_app(settings, service)
    with TestClient(app) as client:
        auth = {"Authorization": f"Bearer {TOKEN}"}
        listing = client.get("/api/files", headers=auth)
        assert listing.status_code == 200
        assert sorted(f["path"] for f in listing.json()) == sorted(visible)
        before = service.timeline("main").events[:]
        for rel in excluded:
            url = f"/api/files/{quote(rel)}"
            assert client.get(url, headers=auth).status_code == 403, rel
            assert client.get(url, params={"download": 1}, headers=auth).status_code == 403, rel
            assert client.get(url).status_code == 401, rel
            assert client.get(signed_link(rel)).status_code == 403, rel
            assert client.get(signed_link(rel, download=True)).status_code == 403, rel
            assert (
                client.get("/api/pdf-text", params={"path": rel}, headers=auth).status_code == 403
            ), rel
            denied = client.post(
                "/api/threads/main/send", json={"text": "", "files": [rel]}, headers=auth
            )
            assert denied.status_code == 400, rel
        assert service.timeline("main").events == before

        for rel in visible:
            data = pdf if rel.endswith(".pdf") else EXAMPLE
            opened = client.get(f"/api/files/{quote(rel)}", headers=auth)
            assert opened.status_code == 200 and opened.content == data
            download = client.get(signed_link(rel, download=True))
            assert download.status_code == 200 and download.content == data
            assert download.headers["content-disposition"].startswith("attachment;")
        assert (
            "%23"
            in client.get(signed_link(visible[0], download=True)).headers["content-disposition"]
        )
        pdf_page = client.get(
            "/api/pdf-text", params={"path": visible[-1], "page": 1}, headers=auth
        )
        assert pdf_page.json()["text"] == "Synthetic page for the library"
        assert pdf_page.headers["cache-control"] == "private, no-store"
        assert client.get("/api/files/absent.txt", headers=auth).status_code == 404


def test_ancestor_data_dir_is_allowed_but_an_identical_root_is_not(tmp_path: Path) -> None:
    ws = tmp_path / "workspace"
    note = put(ws, "note.txt").resolve()
    allowed = WorkspaceFiles(ws, (tmp_path,))
    assert [p for p, _ in allowed.iter_files()] == [note]
    assert allowed.file("note.txt")[0] == note
    private = WorkspaceFiles(ws, (ws,))
    assert list(private.iter_files()) == []
    with pytest.raises(PermissionError):
        private.file("note.txt")
    with pytest.raises(PermissionError):
        private.upload_path("attachments/today/note.txt")
    assert not (ws / "attachments").exists()


def test_listing_does_not_walk_internal_subtrees(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    ws = tmp_path / "workspace"
    note = put(ws, "reports/fixture.txt")
    for folder in (".hidden", "browser-profile", "node_modules", "runtime-data"):
        put(ws, f"{folder}/nested/fixture.txt")
    files = WorkspaceFiles(ws, (ws / "runtime-data",))
    real_scandir = os.scandir
    visited: list[Path] = []

    @contextmanager
    def observe(folder: Path) -> Iterator[Iterator[os.DirEntry[str]]]:
        visited.append(folder)
        with real_scandir(folder) as children:
            yield children

    with monkeypatch.context() as guard:
        guard.setattr(os, "scandir", observe)
        assert [p for p, _ in files.iter_files()] == [note.resolve()]
    assert visited == [files.root, files.root / "reports"]


def test_links_are_not_visible_files(tmp_path: Path) -> None:
    ws = tmp_path / "workspace"
    document = put(ws, "notes/synthetic.txt")
    try:
        (ws / "link.txt").symlink_to(document)
        (ws / "notes-link").symlink_to(document.parent, target_is_directory=True)
        (ws / "broken.txt").symlink_to(ws / "absent.txt")
    except OSError as exc:
        pytest.skip(f"symlinks unavailable: {exc}")
    files = WorkspaceFiles(ws)
    assert [p for p, _ in files.iter_files()] == [document.resolve()]
    for rel in ("link.txt", "notes-link/synthetic.txt", "broken.txt"):
        with pytest.raises(PermissionError):
            files.file(rel)


def test_hard_links_are_not_visible_files(tmp_path: Path) -> None:
    ws = tmp_path / "workspace"
    document = put(ws, "note.txt")
    try:
        (ws / "other-name.txt").hardlink_to(document)
    except OSError as exc:
        pytest.skip(f"hard links unavailable: {exc}")
    files = WorkspaceFiles(ws)
    assert list(files.iter_files()) == []
    for rel in ("other-name.txt", "note.txt"):
        with pytest.raises(PermissionError):
            files.file(rel)


@pytest.mark.skipif(not hasattr(os, "mkfifo"), reason="named pipes require POSIX")
def test_only_regular_files_are_visible(tmp_path: Path) -> None:
    (tmp_path / "folder").mkdir()
    os.mkfifo(tmp_path / "pipe.txt")
    files = WorkspaceFiles(tmp_path)
    assert list(files.iter_files()) == []
    for rel in ("pipe.txt", "folder", "folder/missing.txt"):
        with pytest.raises(FileNotFoundError):
            files.file(rel)


def test_upload_does_not_write_into_an_excluded_folder(settings: Settings) -> None:
    ws = settings.agent.workspace
    settings.data_dir = ws / "attachments"
    service = local_service(settings)
    with TestClient(create_app(settings, service)) as client:
        sent = client.post(
            "/api/files/upload",
            params={"name": "example.txt"},
            content=EXAMPLE,
            headers={"Authorization": f"Bearer {TOKEN}"},
        )
    assert sent.status_code == 400
    assert not list(settings.data_dir.rglob("example.txt"))


def test_upload_does_not_follow_a_linked_parent(settings: Settings) -> None:
    other = settings.agent.workspace.parent / "other"
    other.mkdir()
    try:
        (settings.agent.workspace / "attachments").symlink_to(other, target_is_directory=True)
    except OSError as exc:
        pytest.skip(f"symlinks unavailable: {exc}")
    service = local_service(settings)
    with pytest.raises(ValueError, match="Cannot save the attachment"):
        service.save_upload("note.txt", EXAMPLE)
    assert not list(other.iterdir())


def call(name: str, **args: str) -> ToolCall:
    return ToolCall(function=Function(name=name, arguments=json.dumps(args)))


@pytest.mark.parametrize("mode", ["diff", "explicit", "fallback"])
def test_cards_use_the_same_file_scope(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, mode: str
) -> None:
    ws = tmp_path / "workspace"
    ws.mkdir()
    data = ws / "private-runtime"
    timeline = Timeline("main", tmp_path / "main.json")
    files = WorkspaceFiles(ws, (data,))
    ui = webui.WebUI(EventBus(), lambda _: timeline, workspace_files=files)
    public = "downloads/relatório.txt"
    internal = ["private-runtime/note.txt", "browser-profile/cached.txt", ".draft.txt"]
    if mode == "diff":
        tool = call("shell")
        ui.on_tool_call(tool, "Fixture snapshot")
        for rel in [public, *internal]:
            put(ws, rel)
        ui.on_tool_result(tool, ToolResult())
    elif mode == "explicit":
        for rel in [public, *internal]:
            put(ws, rel)
        tool = call("browser", action="capture_text")
        ui.on_tool_call(tool, "Fixture capture")
        ui.on_tool_result(tool, ToolResult(artifact_paths=[*internal, "absent.txt", public]))
    else:
        for rel in [public, *internal]:
            put(ws, rel)
        monkeypatch.setattr(webui, "_SCAN_CAP", 0)
        assert ui._scan_workspace() is None
        for rel in [*internal, "absent.txt", str((ws / public).resolve())]:
            tool = call("files", action="write", path=rel)
            ui.on_tool_call(tool, "Fixture write")
            ui.on_tool_result(tool, ToolResult())
    assert [e["path"] for e in timeline.events if e["type"] == "artifact"] == [public]
