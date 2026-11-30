"""Thread-safe counters exposed at GET /metrics (also used from the asyncio server's single thread)."""
from __future__ import annotations

import threading
from collections import Counter


class Metrics:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.requests = 0
        self.connections_total = 0
        self.connections_active = 0
        self.by_status: Counter[int] = Counter()

    def connection_opened(self) -> None:
        with self._lock:
            self.connections_total += 1
            self.connections_active += 1

    def connection_closed(self) -> None:
        with self._lock:
            self.connections_active -= 1

    def record(self, status: int) -> None:
        with self._lock:
            self.requests += 1
            self.by_status[status] += 1

    def render(self) -> str:
        with self._lock:
            lines = [f"requests_total {self.requests}", f"connections_total {self.connections_total}",
                     f"connections_active {self.connections_active}"]
            lines += [f"responses_status_{s} {n}" for s, n in sorted(self.by_status.items())]
        return "\n".join(lines) + "\n"
