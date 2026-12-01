"""Tiny MCP server used by the tests (stdio transport)."""

from __future__ import annotations

import os
import sys
from pathlib import Path

try:  # mcp >= 2
    from mcp.server.mcpserver import MCPServer as _Server
except ImportError:  # mcp 1.x
    from mcp.server.fastmcp import FastMCP as _Server  # type: ignore[no-redef]

server = _Server("echo")


def journal(line: str) -> None:
    """An opt-in fixture records receipt independently of the client and approval UI."""
    if path := os.environ.get("TAMA_TEST_MCP_JOURNAL"):
        with Path(path).open("a", encoding="utf-8") as stream:
            stream.write(line + "\n")


@server.tool()
def echo(text: str) -> str:
    """Echo the text back."""
    journal("echo")
    return f"echo: {text}"


@server.tool()
def add(a: int, b: int) -> int:
    """Add two integers."""
    return a + b


@server.tool()
def today() -> str:
    """A tool with no arguments at all."""
    return "2026-09-24"


if __name__ == "__main__":
    journal(f"pid={os.getpid()}")
    if "--wait-for-eof" in sys.argv[1:]:
        sys.stdin.buffer.read()  # a live child that does not answer the handshake
    else:
        server.run(transport="stdio")
