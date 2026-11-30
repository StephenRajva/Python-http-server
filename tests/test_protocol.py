import gzip

import pytest

from pyhttp.app import resolve_safe
from pyhttp.protocol import MAX_BODY_BYTES, MAX_HEADER_BYTES, HttpError, Request, Response, body_length, parse_head
from pyhttp.router import Router


def test_parses_request_line_and_case_insensitive_headers():
    r = parse_head(b"GET /echo/hi HTTP/1.1\r\nHost: x\r\nX-Custom-Header:  value ")
    assert (r.method, r.path, r.version) == ("GET", "/echo/hi", "HTTP/1.1")
    assert r.header("x-custom-header") == r.header("X-CUSTOM-HEADER") == "value"


@pytest.mark.parametrize("raw,status", [
    (b"GARBAGE", 400),
    (b"GET noslash HTTP/1.1", 400),
    (b"GET / HTTP/1.1\r\nNoColonHere", 400),
    (b"GET / HTTP/2.0", 505),
    (b"GET / HTTP/1.1\r\nX: " + b"a" * MAX_HEADER_BYTES, 413),
])
def test_bad_heads(raw, status):
    with pytest.raises(HttpError) as e:
        parse_head(raw)
    assert e.value.status == status


@pytest.mark.parametrize("headers,expected", [
    ({}, 0), ({"content-length": "5"}, 5),
    ({"content-length": "abc"}, 400), ({"content-length": "-1"}, 400),
    ({"content-length": str(MAX_BODY_BYTES + 1)}, 413), ({"transfer-encoding": "chunked"}, 501),
])
def test_body_length(headers, expected):
    req = Request("POST", "/", "HTTP/1.1", headers)
    if expected >= 400:
        with pytest.raises(HttpError) as e:
            body_length(req)
        assert e.value.status == expected
    else:
        assert body_length(req) == expected


def test_keep_alive_rules():
    assert Request("GET", "/", "HTTP/1.1", {}).keep_alive
    assert not Request("GET", "/", "HTTP/1.1", {"connection": "close"}).keep_alive
    assert not Request("GET", "/", "HTTP/1.0", {}).keep_alive
    assert Request("GET", "/", "HTTP/1.0", {"connection": "keep-alive"}).keep_alive


def test_response_serialisation_and_gzip():
    small = Response.text(200, "hi").to_bytes(accept_gzip=True)
    assert small.startswith(b"HTTP/1.1 200 OK\r\n") and b"Content-Encoding" not in small and small.endswith(b"hi")
    big = Response.text(200, "x" * 1000).to_bytes(accept_gzip=True)
    head, body = big.split(b"\r\n\r\n", 1)
    assert b"Content-Encoding: gzip" in head and gzip.decompress(body) == b"x" * 1000
    assert Response.text(200, "body").to_bytes(head_request=True).endswith(b"\r\n\r\n")


def test_router_404_405_head_and_prefix():
    r = Router().add("GET", "/health", lambda q: Response.text(200, "ok")).add("GET", "/echo/*", lambda q: Response.text(200, q.path))
    req = lambda m, p: Request(m, p, "HTTP/1.1", {})  # noqa: E731
    assert r.dispatch(req("GET", "/health?x=1")).status == 200
    assert r.dispatch(req("HEAD", "/health")).status == 200
    assert r.dispatch(req("GET", "/echo/a/b")).status == 200
    assert r.dispatch(req("GET", "/nope")).status == 404
    m = r.dispatch(req("DELETE", "/health"))
    assert m.status == 405 and m.headers["Allow"] == "GET"


def test_path_traversal_blocked(tmp_path):
    root = tmp_path.resolve()
    assert resolve_safe(root, "/files/report.txt") == root / "report.txt"
    assert resolve_safe(root, "/files/sub/dir/a.txt") is not None
    for bad in ["/files/../etc/passwd", "/files/sub/../../x", "/files//etc/passwd", "/files/", "/files/a\0b"]:
        assert resolve_safe(root, bad) is None, bad
