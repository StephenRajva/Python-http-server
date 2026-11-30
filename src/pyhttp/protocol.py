"""HTTP/1.1 message parsing and serialisation (pure functions, no I/O)."""
from __future__ import annotations

import gzip
from dataclasses import dataclass, field

MAX_HEADER_BYTES = 8 * 1024
MAX_BODY_BYTES = 1024 * 1024
GZIP_MIN_BYTES = 256

REASONS = {
    200: "OK", 201: "Created", 400: "Bad Request", 403: "Forbidden", 404: "Not Found",
    405: "Method Not Allowed", 413: "Content Too Large", 500: "Internal Server Error",
    501: "Not Implemented", 505: "HTTP Version Not Supported",
}


class HttpError(Exception):
    """A protocol error that maps to an HTTP status code."""

    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


@dataclass
class Request:
    method: str
    path: str
    version: str
    headers: dict[str, str]          # names are lower-cased: header lookup is case-insensitive
    body: bytes = b""

    def header(self, name: str, default: str | None = None) -> str | None:
        return self.headers.get(name.lower(), default)

    @property
    def keep_alive(self) -> bool:
        conn = (self.header("connection") or "").lower()
        if self.version == "HTTP/1.0":
            return conn == "keep-alive"
        return conn != "close"


def parse_head(head: bytes) -> Request:
    """Parse the request line and headers (everything before the blank line)."""
    if len(head) > MAX_HEADER_BYTES:
        raise HttpError(413, "Headers too large")
    try:
        text = head.decode("iso-8859-1")
    except UnicodeDecodeError:  # pragma: no cover - latin-1 decodes any byte
        raise HttpError(400, "Undecodable headers")
    lines = text.split("\r\n")
    parts = lines[0].split(" ")
    if len(parts) != 3 or not parts[0] or not parts[1].startswith("/"):
        raise HttpError(400, "Malformed request line")
    method, path, version = parts
    if version not in ("HTTP/1.1", "HTTP/1.0"):
        raise HttpError(505, "HTTP version not supported")
    headers: dict[str, str] = {}
    for line in lines[1:]:
        name, sep, value = line.partition(":")
        if not sep or not name.strip():
            raise HttpError(400, "Malformed header")
        headers[name.strip().lower()] = value.strip()
    return Request(method, path, version, headers)


def body_length(req: Request) -> int:
    """How many body bytes to read, validating Content-Length and rejecting chunked bodies."""
    raw = req.header("content-length")
    if raw is None:
        if req.header("transfer-encoding"):
            raise HttpError(501, "Chunked request bodies are not supported")
        return 0
    if not raw.isdigit():
        raise HttpError(400, "Invalid Content-Length")
    n = int(raw)
    if n > MAX_BODY_BYTES:
        raise HttpError(413, "Body too large")
    return n


@dataclass
class Response:
    status: int
    body: bytes = b""
    headers: dict[str, str] = field(default_factory=dict)

    @classmethod
    def text(cls, status: int, text: str) -> "Response":
        return cls(status, text.encode("utf-8"), {"Content-Type": "text/plain; charset=utf-8"})

    def to_bytes(self, accept_gzip: bool = False, keep_alive: bool = True, head_request: bool = False) -> bytes:
        payload = self.body
        headers = dict(self.headers)
        if accept_gzip and len(payload) >= GZIP_MIN_BYTES:
            payload = gzip.compress(payload)
            headers["Content-Encoding"] = "gzip"
        headers["Content-Length"] = str(len(payload))
        headers["Connection"] = "keep-alive" if keep_alive else "close"
        headers.setdefault("Server", "pyhttp/1.0")
        lines = [f"HTTP/1.1 {self.status} {REASONS.get(self.status, 'Unknown')}"]
        lines += [f"{k}: {v}" for k, v in headers.items()]
        head = ("\r\n".join(lines) + "\r\n\r\n").encode("iso-8859-1")
        return head if head_request else head + payload
