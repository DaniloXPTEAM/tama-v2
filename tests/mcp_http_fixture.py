"""A synthetic 2025-06-18 Streamable HTTP peer on a real loopback socket.

The first tool invocation appends an effect before the response is cut. There is
no deduplication: a repeated POST would append another effect. An optional SSE
cursor lets a GET read the stored response without entering the tool again.
"""

from __future__ import annotations

import json
import threading
from collections.abc import Iterator
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, HTTPServer
from itertools import count
from typing import Any

_PATH = "/mcp"
_VERSION = "2025-06-18"
_TOOL = {
    "name": "record",
    "description": "Append a synthetic marker to the fixture's effect journal.",
    "inputSchema": {
        "type": "object",
        "properties": {"marker": {"type": "string"}},
        "required": ["marker"],
    },
}


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 5

    @property
    def fixture(self) -> MCPHTTPFixture:
        assert isinstance(self.server, MCPHTTPFixture)
        return self.server

    def _reply(
        self,
        status: int,
        body: bytes = b"",
        *,
        mime: str = "application/json",
        session: str = "",
        missing_bytes: int = 0,
    ) -> None:
        self.send_response(status)
        self.send_header("Content-Type", mime)
        if status != 204:
            self.send_header("Content-Length", str(len(body) + missing_bytes))
        if session:
            self.send_header("Mcp-Session-Id", session)
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        if body:
            self.wfile.write(body)

    def _json(self, message: dict[str, Any], status: int = 200, session: str = "") -> None:
        self._reply(status, json.dumps({"jsonrpc": "2.0", **message}).encode(), session=session)

    def _error(self, status: int, code: int, message: str, request_id: Any = None) -> None:
        self._json({"id": request_id, "error": {"code": code, "message": message}}, status)

    def do_POST(self) -> None:  # noqa: N802 - HTTP verb handlers
        if self.path != _PATH:
            self.send_error(404)
            return
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        method, request_id = request["method"], request.get("id")
        session = self.headers.get("Mcp-Session-Id", "")
        peer = self.fixture
        if method == "initialize":
            session = f"session-{next(peer.session_ids)}"
            peer.sessions[session] = None
            peer.journal.append(("initialize", session, ""))
            self._json(
                {
                    "id": request_id,
                    "result": {
                        "protocolVersion": _VERSION,
                        "capabilities": {"tools": {}},
                        "serverInfo": {"name": "synthetic-journal", "version": "1"},
                    },
                },
                session=session,
            )
            return
        if method == "server/discover":  # MCP 2.x can probe before the legacy initialize
            self._error(200, -32601, "Method not found", request_id)
            return
        marker = request["params"]["arguments"]["marker"] if method == "tools/call" else ""
        if method in ("tools/list", "tools/call"):
            peer.journal.append((method, session, marker))
        if not session or session not in peer.sessions:
            self._error(404, -32600, "Unknown fixture session")
        elif request_id is None:
            self._reply(202)
        elif method == "tools/list":
            self._json({"id": request_id, "result": {"tools": [_TOOL]}})
        elif method == "tools/call":
            assert request["params"]["name"] == _TOOL["name"]
            peer.journal.append(("effect", session, marker))
            result = {"content": [{"type": "text", "text": f"recorded: {marker}"}]}
            if marker == "interrupted":
                prefix = b": fixture started the response\n\n"
                reply = json.dumps({"jsonrpc": "2.0", "id": request_id, "result": result})
                terminal = f"event: message\ndata: {reply}\n\n".encode()
                if peer.resumable:
                    peer.sessions[session] = terminal
                    prefix = f"id: {session}-cursor\nretry: 20\ndata:\n\n".encode()
                # Announce a body that includes the terminal event, then close the TCP stream
                # before sending it. Even a client that discards the partial reply saw the POST.
                peer.journal.append(("cut", session, marker))
                self._reply(200, prefix, mime="text/event-stream", missing_bytes=len(terminal))
            else:
                self._json({"id": request_id, "result": result})
        else:
            self._error(200, -32601, "Method not found", request_id)

    def do_GET(self) -> None:  # noqa: N802
        if self.path != _PATH:
            self.send_error(404)
            return
        cursor = self.headers.get("Last-Event-ID")
        if not cursor:
            self._reply(405)  # no general SSE stream, only the resumption of a POST response
            return
        session = self.headers.get("Mcp-Session-Id", "")
        self.fixture.journal.append(("GET resume", session, cursor))
        reply = self.fixture.sessions.get(session)
        if reply is not None and cursor == f"{session}-cursor":
            self._reply(200, reply, mime="text/event-stream")
        else:
            self._error(404, -32600, "Unknown fixture cursor")

    def do_DELETE(self) -> None:  # noqa: N802
        session = self.headers.get("Mcp-Session-Id", "")
        self.fixture.journal.append(("DELETE", session, ""))
        if self.path == _PATH and session in self.fixture.sessions:
            del self.fixture.sessions[session]
            self._reply(204)
        else:
            self._error(404, -32600, "Unknown fixture session")

    def log_message(self, *args: Any) -> None:
        pass


class MCPHTTPFixture(HTTPServer):
    def __init__(self, resumable: bool) -> None:
        self.resumable = resumable
        self.session_ids = count(1)
        self.sessions: dict[str, bytes | None] = {}
        self.journal: list[tuple[str, str, str]] = []
        super().__init__(("127.0.0.1", 0), _Handler)

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.server_port}{_PATH}"


@contextmanager
def mcp_http_peer(*, resumable: bool) -> Iterator[MCPHTTPFixture]:
    with MCPHTTPFixture(resumable) as peer:
        thread = threading.Thread(
            target=peer.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True
        )
        thread.start()
        try:
            yield peer
        finally:
            peer.shutdown()
            thread.join(timeout=5)
            assert not thread.is_alive()
