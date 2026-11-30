# pyhttp: an HTTP/1.1 server from raw TCP sockets in pure Python

![build-and-test](https://github.com/StephenRajva/python-http-server/actions/workflows/ci.yml/badge.svg)

A zero-dependency web server built on Python's `socket` and `asyncio` modules, to understand what frameworks like Flask and FastAPI hide: TCP streams, HTTP parsing, keep-alive, concurrency models, compression and defensive input handling. The same protocol and routing code runs on **two concurrency models**: a thread pool with blocking sockets, and a single-threaded `asyncio` event loop.

**Author:** Stephen Raj V.A. · [LinkedIn](https://linkedin.com/in/stephenrajva)

## Features
| Area | What it does |
|---|---|
| Protocol | Parses HTTP/1.1 and 1.0 request lines and headers (case-insensitive), `Content-Length` bodies, `HEAD` |
| Connections | Persistent keep-alive connections (up to 1,000 requests each), idle timeout, `Connection: close` |
| Concurrency | `--mode threaded`: blocking sockets on a `ThreadPoolExecutor`. `--mode async`: `asyncio` streams, one coroutine per connection. Lock-protected metrics |
| Routing | Exact and prefix routes; **404** for unknown paths, **405 + `Allow`** for wrong methods |
| Defensive input | **400** malformed requests, **413** headers > 8 KB or body > 1 MB, **505** other HTTP versions, **501** chunked bodies, **403** path traversal (`../`, absolute paths, NUL bytes) |
| Content | `gzip` when the client accepts it and the body is ≥ 256 bytes; file upload/download under a sandboxed root |
| Operations | `/health`, Prometheus-style `/metrics`, graceful shutdown on Ctrl+C / SIGTERM |
| Tooling | A load generator and **28 pytest tests**: unit tests, plus real-socket integration tests that run against *both* server modes |

## Run it
```bash
pip install pytest               # the server itself needs only the standard library
pytest -q                        # 28 tests
PYTHONPATH=src python -m pyhttp.app --port 8080 --mode async      # or: --mode threaded --threads 16
curl -i localhost:8080/echo/hello
curl -i --compressed localhost:8080/metrics
curl -i --data-binary @README.md localhost:8080/files/readme-copy.md
curl -i --path-as-is localhost:8080/files/../../etc/passwd        # -> 403
PYTHONPATH=src python -m pyhttp.loadtest localhost 8080 50 400 /health
```

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/` | banner |
| GET | `/health` | `OK` |
| GET | `/metrics` | request, connection and status counters |
| GET | `/echo/{text}` | the text |
| POST | `/echo` | the request body |
| GET / POST | `/files/{path}` | download / upload within the `--dir` root (default `public/`) |

## Benchmark (50 clients × 400 keep-alive requests to `/health`)
Measured on a 2-vCPU Linux container with the load generator on the same machine, so read these as relative numbers:

| Mode | Requests | Errors | Throughput | p50 | p95 |
|---|---|---|---|---|---|
| Threaded, 16 workers | 20,000 | 0 | ~11.5k req/s | 1.06 ms | 3.51 ms |
| Threaded, 64 workers | 20,000 | 0 | ~13.2k req/s | 2.74 ms | 9.08 ms |
| asyncio event loop | 20,000 | 0 | **~19.1k req/s** | 2.18 ms | 4.66 ms |

**What this shows.**
- **The GIL:** only one thread runs Python bytecode at a time, so extra OS threads mostly add switching and lock contention. 64 threads gain a little throughput but triple median latency.
- **Keep-alive pins threads:** in threaded mode each open connection holds a worker, so with 16 workers the other 34 clients wait in the accept queue. That wait is *not* in these latencies.
- **asyncio** serves all 50 connections from one thread, with no thread switching, and wins on throughput for this I/O-bound workload. The trade-off: any slow, blocking handler would stall every connection.

## Layout
```
src/pyhttp/protocol.py         request parsing, limits, response serialisation (pure, no I/O)
src/pyhttp/router.py           routing with 404/405
src/pyhttp/server_threaded.py  blocking sockets + ThreadPoolExecutor
src/pyhttp/server_async.py     asyncio streams on an event loop
src/pyhttp/app.py              routes, sandboxed file handlers, CLI
src/pyhttp/loadtest.py         concurrent keep-alive load generator
tests/                         28 pytest tests
docs/design.md                 request lifecycle, concurrency models, security choices
docs/interview-notes.md        likely questions and answers
```

## Not implemented (yet)
TLS, chunked request bodies, HTTP/2, running blocking handlers in an executor from the asyncio server.

## History
This project was first written in Java 21 (thread pool vs virtual threads) and then rewritten in Python. The Java version is in the git history.

## License
[MIT](LICENSE)
