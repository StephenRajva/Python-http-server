"""Tiny load generator: C concurrent clients, each sending N GET requests over keep-alive connections.

python -m pyhttp.loadtest [host] [port] [clients] [requests_per_client] [path]
"""
from __future__ import annotations

import socket
import statistics
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass


@dataclass
class Result:
    requests: int
    errors: int
    seconds: float
    p50_ms: float
    p95_ms: float

    @property
    def throughput(self) -> float:
        return self.requests / self.seconds


def _read_response(f) -> tuple[int, bool] | None:
    status_line = f.readline()
    if not status_line:
        return None                       # server closed the connection
    status = int(status_line.split()[1])
    length, close = 0, False
    while (line := f.readline()) not in (b"\r\n", b"\n", b""):
        name, _, value = line.decode("iso-8859-1").partition(":")
        if name.lower() == "content-length":
            length = int(value)
        elif name.lower() == "connection" and "close" in value.lower():
            close = True
    f.read(length)
    return status, close


def _client(host: str, port: int, n: int, path: str) -> list[float]:
    lat: list[float] = []
    req = f"GET {path} HTTP/1.1\r\nHost: {host}\r\n\r\n".encode()
    sock = f = None
    try:
        for _ in range(n):
            if sock is None:
                sock = socket.create_connection((host, port), timeout=10)
                f = sock.makefile("rb")
            t0 = time.perf_counter()
            sock.sendall(req)
            r = _read_response(f)
            if r is None:                 # reconnect and count an error
                lat.append(-1)
                f.close(); sock.close(); sock = f = None
                continue
            status, close = r
            lat.append((time.perf_counter() - t0) * 1000 if status == 200 else -1)
            if close:
                f.close(); sock.close(); sock = f = None
    finally:
        if sock:
            f.close(); sock.close()
    return lat


def run(host: str = "localhost", port: int = 8080, clients: int = 50, per_client: int = 200, path: str = "/health") -> Result:
    t0 = time.perf_counter()
    with ThreadPoolExecutor(max_workers=clients) as pool:   # the with-block always shuts the pool down
        results = list(pool.map(lambda _: _client(host, port, per_client, path), range(clients)))
    secs = time.perf_counter() - t0
    ok = sorted(x for r in results for x in r if x >= 0)
    errors = sum(1 for r in results for x in r if x < 0)
    p95 = ok[min(len(ok) - 1, int(len(ok) * 0.95))] if ok else float("nan")
    return Result(clients * per_client, errors, secs, statistics.median(ok) if ok else float("nan"), p95)


if __name__ == "__main__":
    a = sys.argv[1:]
    r = run(a[0] if a else "localhost", int(a[1]) if len(a) > 1 else 8080, int(a[2]) if len(a) > 2 else 50,
            int(a[3]) if len(a) > 3 else 200, a[4] if len(a) > 4 else "/health")
    print(f"{r.requests} requests, {r.errors} errors, {r.seconds:.2f} s, {r.throughput:.0f} req/s, "
          f"p50 {r.p50_ms:.2f} ms, p95 {r.p95_ms:.2f} ms")
