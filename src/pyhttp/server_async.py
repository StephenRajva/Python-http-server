"""Non-blocking server: asyncio streams, one coroutine per connection on a single event-loop thread."""
from __future__ import annotations

import asyncio
import logging
import threading

from .metrics import Metrics
from .protocol import MAX_HEADER_BYTES, HttpError, Response, body_length, parse_head
from .router import Router

log = logging.getLogger(__name__)
MAX_REQUESTS_PER_CONNECTION = 1000


class AsyncServer:
    """Runs its own event loop in a background thread so it can be started/stopped like ThreadedServer."""

    def __init__(self, router: Router, metrics: Metrics, idle_timeout: float = 5.0):
        self.router, self.metrics, self.idle_timeout = router, metrics, idle_timeout
        self._loop = asyncio.new_event_loop()
        self._thread = threading.Thread(target=self._loop.run_forever, name="event-loop", daemon=True)
        self._server: asyncio.base_events.Server | None = None
        self._tasks: set[asyncio.Task] = set()
        self._running = False

    def start(self, port: int = 0) -> int:
        self._thread.start()
        fut = asyncio.run_coroutine_threadsafe(
            asyncio.start_server(self._handle, "0.0.0.0", port, limit=MAX_HEADER_BYTES, backlog=128), self._loop)
        self._server = fut.result(5)
        self._running = True
        return self._server.sockets[0].getsockname()[1]

    async def _read_head(self, reader: asyncio.StreamReader) -> bytes | None:
        try:
            raw = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), self.idle_timeout)
        except asyncio.IncompleteReadError as e:
            if not e.partial:
                return None
            raise HttpError(400, "Connection closed mid-request")
        except asyncio.LimitOverrunError:
            raise HttpError(413, "Headers too large")
        except ValueError:            # the StreamReader buffer limit was exceeded
            raise HttpError(413, "Headers too large")
        return raw[:-4]

    async def _handle(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        task = asyncio.current_task()
        self._tasks.add(task)
        self.metrics.connection_opened()
        try:
            for served in range(MAX_REQUESTS_PER_CONNECTION):
                try:
                    head = await self._read_head(reader)
                    if head is None:
                        return
                    req = parse_head(head)
                    n = body_length(req)
                    try:
                        req.body = await asyncio.wait_for(reader.readexactly(n), self.idle_timeout) if n else b""
                    except asyncio.IncompleteReadError:
                        raise HttpError(400, "Body shorter than Content-Length")
                except HttpError as e:
                    writer.write(Response.text(e.status, f"{e}\n").to_bytes(keep_alive=False))
                    await writer.drain()
                    self.metrics.record(e.status)
                    return
                try:
                    resp = self.router.dispatch(req)   # handlers are short and synchronous
                except Exception:
                    log.exception("handler error")
                    resp = Response.text(500, "Internal server error\n")
                keep = req.keep_alive and self._running and served + 1 < MAX_REQUESTS_PER_CONNECTION
                gz = "gzip" in (req.header("accept-encoding") or "")
                writer.write(resp.to_bytes(gz, keep, req.method == "HEAD"))
                await writer.drain()
                self.metrics.record(resp.status)
                if not keep:
                    return
        except (asyncio.TimeoutError, ConnectionError, asyncio.CancelledError):
            pass
        finally:
            writer.close()
            self.metrics.connection_closed()
            self._tasks.discard(task)

    async def _shutdown(self) -> None:
        self._server.close()
        for t in list(self._tasks):          # idle keep-alive connections would otherwise block shutdown
            t.cancel()
        await asyncio.sleep(0)

    def close(self) -> None:
        self._running = False
        if self._server:
            asyncio.run_coroutine_threadsafe(self._shutdown(), self._loop).result(5)
        self._loop.call_soon_threadsafe(self._loop.stop)
        self._thread.join(5)
