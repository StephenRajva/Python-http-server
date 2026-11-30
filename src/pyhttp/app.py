"""Routes and the command-line entry point.

python -m pyhttp.app [--port 8080] [--mode threaded|async] [--threads 16] [--dir public]
"""
from __future__ import annotations

import argparse
import mimetypes
import signal
import threading
from pathlib import Path

from .metrics import Metrics
from .protocol import Request, Response
from .router import Router


def resolve_safe(root: Path, request_path: str) -> Path | None:
    """Map /files/<name> to a path inside root; anything that escapes root (../, absolute) is rejected."""
    name = request_path.split("?", 1)[0][len("/files/"):]
    if not name or "\0" in name:
        return None
    candidate = (root / name.lstrip("/") if not name.startswith("/") else Path(name)).resolve()
    return candidate if candidate.is_relative_to(root) and candidate != root else None


def build_router(file_root: Path, metrics: Metrics) -> Router:
    root = file_root.resolve()

    def serve_file(req: Request) -> Response:
        p = resolve_safe(root, req.path)
        if p is None:
            return Response.text(403, "Forbidden\n")
        if not p.is_file():
            return Response.text(404, "No such file\n")
        ctype = mimetypes.guess_type(p.name)[0] or "application/octet-stream"
        return Response(200, p.read_bytes(), {"Content-Type": ctype})

    def save_file(req: Request) -> Response:
        p = resolve_safe(root, req.path)
        if p is None:
            return Response.text(403, "Forbidden\n")
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(req.body)
        return Response.text(201, f"Saved {len(req.body)} bytes\n")

    return (Router()
            .add("GET", "/", lambda r: Response.text(200, "pyhttp is running. Try /health, /echo/hello, /metrics, /files/<name>\n"))
            .add("GET", "/health", lambda r: Response.text(200, "OK\n"))
            .add("GET", "/metrics", lambda r: Response.text(200, metrics.render()))
            .add("GET", "/echo/*", lambda r: Response.text(200, r.path[len("/echo/"):] + "\n"))
            .add("POST", "/echo", lambda r: Response(200, r.body, {"Content-Type": "application/octet-stream"}))
            .add("GET", "/files/*", serve_file)
            .add("POST", "/files/*", save_file))


def main(argv: list[str] | None = None) -> None:
    from .server_async import AsyncServer
    from .server_threaded import ThreadedServer

    ap = argparse.ArgumentParser(description="HTTP/1.1 server on raw sockets")
    ap.add_argument("--port", type=int, default=8080)
    ap.add_argument("--mode", choices=["threaded", "async"], default="threaded")
    ap.add_argument("--threads", type=int, default=16)
    ap.add_argument("--dir", default="public")
    a = ap.parse_args(argv)
    metrics = Metrics()
    router = build_router(Path(a.dir), metrics)
    server = (ThreadedServer(router, metrics, workers=a.threads) if a.mode == "threaded"
              else AsyncServer(router, metrics))
    port = server.start(a.port)
    desc = f"{a.threads} worker threads" if a.mode == "threaded" else "asyncio event loop"
    print(f"Listening on http://localhost:{port} ({desc}, files from {Path(a.dir).resolve()}). Ctrl+C to stop.", flush=True)
    stop = threading.Event()
    signal.signal(signal.SIGINT, lambda *_: stop.set())
    signal.signal(signal.SIGTERM, lambda *_: stop.set())
    stop.wait()
    server.close()


if __name__ == "__main__":
    main()
