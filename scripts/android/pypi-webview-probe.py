#!/usr/bin/env python3
"""Tunnel one public TLS origin for the fresh WebView guest. No HTTP is fetched here."""

import selectors
import socket
import socketserver
import sys
from pathlib import Path
from time import monotonic

ORIGIN = "pypi.org"


class PypiOnly(socketserver.StreamRequestHandler):
    rbufsize = 0

    def handle(self) -> None:
        self.connection.settimeout(5)
        try:
            expected = f"CONNECT {ORIGIN}:443 HTTP/1.1\r\n".encode("ascii")
            if self.rfile.readline(256) != expected:
                self.wfile.write(b"HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n")
                return
            for _ in range(24):
                header = self.rfile.readline(2048)
                if header == b"\r\n":
                    break
                if not header.endswith(b"\r\n"):
                    return
            else:
                return
            with socket.create_connection((ORIGIN, 443), timeout=8) as remote:
                CONNECTED.touch()
                self.wfile.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
                self.relay(remote)
        except (OSError, ValueError):
            # Do not log headers, TLS bytes or addresses from a socket failure.
            return

    def relay(self, remote: socket.socket) -> None:
        deadline = monotonic() + 45
        copied = {self.connection: 512 * 1024, remote: 4 * 1024 * 1024}
        with selectors.DefaultSelector() as ready:
            ready.register(self.connection, selectors.EVENT_READ, remote)
            ready.register(remote, selectors.EVENT_READ, self.connection)
            while (remaining := deadline - monotonic()) > 0:
                for key, _ in ready.select(min(remaining, 3)):
                    data = key.fileobj.recv(min(copied[key.fileobj] + 1, 32768))
                    if not data or len(data) > copied[key.fileobj]:
                        return
                    copied[key.fileobj] -= len(data)
                    key.data.sendall(data)
                    if key.fileobj is remote:
                        TRANSFERRED.touch()


class PrivateRelay(socketserver.ThreadingTCPServer):
    daemon_threads = True

    def handle_error(self, request: socket.socket, client_address: tuple[str, int]) -> None:
        pass


if __name__ == "__main__":
    ready_file, CONNECTED, TRANSFERRED = map(Path, sys.argv[1:])
    with PrivateRelay(("127.0.0.1", 0), PypiOnly) as server:
        ready_file.write_text(str(server.server_address[1]), encoding="ascii")
        server.serve_forever()
