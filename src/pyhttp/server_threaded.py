"""Blocking-socket server: one connection per task on a fixed ThreadPoolExecutor."""
from __future__ import annotations

import logging
import socket
import threading
from concurrent.futures import ThreadPoolExecutor

from .metrics import Metrics
from .protocol import MAX_HEADER_BYTES, HttpError, Response, body_length, parse_head
from .router import Router

log = logging.getLogger(__name__)
MAX_REQUESTS_PER_CONNECTION = 1000   # same default as nginx keepalive_requests


def read_head(rfile) -> bytes | None:
    """Read up to the blank line ending the headers. None = client closed before sending anything."""
    buf = bytearray()
    while True:
        line = rfile.readline(MAX_HEADER_BYTES + 1)
        if not line:
            if not buf:
                return None
            raise HttpError(400, "Connection closed mid-request")
        if line in (b"\r\n", b"\n"):
            return bytes(buf).rstrip(b"\r\n")
        buf += line
        if len(buf) > MAX_HEADER_BYTES:
            raise HttpError(413, "Headers too large")


class ThreadedServer:
    def __init__(self, router: Router, metrics: Metrics, workers: int = 16, idle_timeout: float = 5.0):
        self.router, self.metrics, self.idle_timeout = router, metrics, idle_timeout
        self.pool = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="worker")
        self._running = False
        self._sock: socket.socket | None = None
        self._acceptor: threading.Thread | None = None

    def start(self, port: int = 0) -> int:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("0.0.0.0", port))
        s.listen(128)
        s.settimeout(0.5)          # lets the accept loop notice shutdown
        self._sock, self._running = s, True
        self._acceptor = threading.Thread(target=self._accept_loop, name="acceptor", daemon=True)
        self._acceptor.start()
        return s.getsockname()[1]

    def _accept_loop(self) -> None:
        while self._running:
            try:
                conn, _ = self._sock.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            self.metrics.connection_opened()
            self.pool.submit(self._handle, conn)

    def _handle(self, conn: socket.socket) -> None:
        conn.settimeout(self.idle_timeout)
        rfile = conn.makefile("rb")
        try:
            for served in range(MAX_REQUESTS_PER_CONNECTION):
                try:
                    head = read_head(rfile)
                    if head is None:
                        return
                    req = parse_head(head)
                    n = body_length(req)
                    req.body = rfile.read(n) if n else b""
                    if len(req.body) != n:
                        raise HttpError(400, "Body shorter than Content-Length")
                except HttpError as e:
                    conn.sendall(Response.text(e.status, f"{e}\n").to_bytes(keep_alive=False))
                    self.metrics.record(e.status)
                    return
                try:
                    resp = self.router.dispatch(req)
                except Exception:  # never leak a stack trace to the client
                    log.exception("handler error")
                    resp = Response.text(500, "Internal server error\n")
                keep = req.keep_alive and self._running and served + 1 < MAX_REQUESTS_PER_CONNECTION
                gz = "gzip" in (req.header("accept-encoding") or "")
                conn.sendall(resp.to_bytes(gz, keep, req.method == "HEAD"))
                self.metrics.record(resp.status)
                if not keep:
                    return
        except (socket.timeout, ConnectionError):
            pass                     # idle keep-alive connection or client went away
        finally:
            rfile.close()
            conn.close()
            self.metrics.connection_closed()

    def close(self) -> None:
        """Stop accepting; let in-flight connections finish (they end at their idle timeout)."""
        self._running = False
        if self._sock:
            self._sock.close()
        if self._acceptor:
            self._acceptor.join(2)
        self.pool.shutdown(wait=True)
