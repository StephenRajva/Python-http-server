"""End-to-end tests over real sockets; each runs against the threaded AND the asyncio server."""
import gzip
import socket

from pyhttp import loadtest


def _read(f, head=False):
    status = int(f.readline().split()[1])
    headers = {}
    while (line := f.readline()) not in (b"\r\n", b""):
        k, _, v = line.decode("iso-8859-1").partition(":")
        headers[k.strip().lower()] = v.strip()
    body = b"" if head else f.read(int(headers.get("content-length", 0)))
    return status, headers, body


def send(port, raw: bytes):
    with socket.create_connection(("localhost", port), timeout=5) as s, s.makefile("rb") as f:
        s.sendall(raw)
        return _read(f, head=raw.startswith(b"HEAD"))


def test_routes_and_errors(server):
    p = server["port"]
    assert send(p, b"GET /health HTTP/1.1\r\nConnection: close\r\n\r\n")[::2] == (200, b"OK\n")
    assert send(p, b"GET /missing HTTP/1.1\r\nConnection: close\r\n\r\n")[0] == 404
    status, headers, _ = send(p, b"DELETE /health HTTP/1.1\r\nConnection: close\r\n\r\n")
    assert status == 405 and headers["allow"] == "GET"
    assert send(p, b"NONSENSE\r\n\r\n")[0] == 400
    assert send(p, b"GET /echo/hello HTTP/1.1\r\nConnection: close\r\n\r\n")[2] == b"hello\n"
    status, headers, body = send(p, b"HEAD /health HTTP/1.1\r\nConnection: close\r\n\r\n")
    assert status == 200 and headers["content-length"] == "3" and body == b""


def test_oversized_headers_rejected(server):
    raw = b"GET / HTTP/1.1\r\nX: " + b"a" * 9000 + b"\r\n\r\n"
    assert send(server["port"], raw)[0] == 413


def test_keep_alive_reuses_one_connection(server):
    with socket.create_connection(("localhost", server["port"]), timeout=5) as s, s.makefile("rb") as f:
        for i in range(3):
            s.sendall(f"GET /echo/{i} HTTP/1.1\r\nHost: x\r\n\r\n".encode())
            status, headers, body = _read(f)
            assert body == f"{i}\n".encode() and headers["connection"] == "keep-alive"
    assert server["metrics"].connections_total == 1


def test_gzip_for_large_bodies(server):
    payload = b"telemetry-sample;" * 100
    raw = (b"POST /echo HTTP/1.1\r\nAccept-Encoding: gzip\r\nConnection: close\r\nContent-Length: "
           + str(len(payload)).encode() + b"\r\n\r\n" + payload)
    status, headers, body = send(server["port"], raw)
    assert headers["content-encoding"] == "gzip" and len(body) < len(payload)
    assert gzip.decompress(body) == payload


def test_file_upload_download_and_traversal(server):
    p = server["port"]
    up = send(p, b"POST /files/notes/a.txt HTTP/1.1\r\nConnection: close\r\nContent-Length: 5\r\n\r\nhello")
    assert up[0] == 201 and (server["dir"] / "notes" / "a.txt").read_bytes() == b"hello"
    assert send(p, b"GET /files/notes/a.txt HTTP/1.1\r\nConnection: close\r\n\r\n")[2] == b"hello"
    assert send(p, b"GET /files/../../etc/passwd HTTP/1.1\r\nConnection: close\r\n\r\n")[0] == 403
    assert send(p, b"GET /files/none.txt HTTP/1.1\r\nConnection: close\r\n\r\n")[0] == 404


def test_concurrent_clients(server):
    r = loadtest.run("localhost", server["port"], clients=20, per_client=50)
    assert (r.requests, r.errors) == (1000, 0)
    assert server["metrics"].requests >= 1000
