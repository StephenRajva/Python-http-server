"""Maps (method, path pattern) to handlers. Patterns are exact paths or prefixes ending in '/*'."""
from __future__ import annotations

from typing import Callable

from .protocol import Request, Response

Handler = Callable[[Request], Response]


class Router:
    def __init__(self) -> None:
        self._routes: list[tuple[str, str, Handler]] = []

    def add(self, method: str, pattern: str, handler: Handler) -> "Router":
        self._routes.append((method, pattern, handler))
        return self

    @staticmethod
    def _matches(pattern: str, path: str) -> bool:
        return path.startswith(pattern[:-1]) if pattern.endswith("/*") else path == pattern

    def dispatch(self, req: Request) -> Response:
        """404 if nothing matches the path; 405 + Allow if the path exists for other methods."""
        path = req.path.split("?", 1)[0]
        method = "GET" if req.method == "HEAD" else req.method
        allowed = []
        for m, pattern, handler in self._routes:
            if not self._matches(pattern, path):
                continue
            if m == method:
                return handler(req)
            allowed.append(m)
        if not allowed:
            return Response.text(404, f"Not found: {path}\n")
        r = Response.text(405, "Method not allowed\n")
        r.headers["Allow"] = ", ".join(allowed)
        return r
