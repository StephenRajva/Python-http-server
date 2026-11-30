# java-http-server: an HTTP/1.1 server from raw TCP sockets in Java 21

![build-and-test](https://github.com/StephenRajva/java-http-server/actions/workflows/ci.yml/badge.svg)

A zero-dependency web server built on `java.net.ServerSocket`, to understand what frameworks hide: TCP connections, HTTP parsing, keep-alive, concurrency, compression and defensive input handling.

**Author:** Stephen Raj V.A. · [LinkedIn](https://linkedin.com/in/stephenrajva)

## Features
| Area | What it does |
|---|---|
| Protocol | Parses HTTP/1.1 and 1.0 request lines and headers (case-insensitive), `Content-Length` bodies, `HEAD` |
| Connections | Persistent keep-alive connections (up to 1,000 requests each), idle timeout, `Connection: close` |
| Concurrency | One task per connection on a **fixed thread pool** or **Java 21 virtual threads** (`--virtual`); thread-safe metrics with `LongAdder`/`AtomicInteger` |
| Routing | Exact and prefix routes; **404** for unknown paths, **405 + `Allow`** for wrong methods |
| Defensive input | **400** malformed requests, **413** headers > 8 KB or body > 1 MB, **505** other HTTP versions, **501** chunked bodies, **403** path traversal (`../`, absolute paths) |
| Content | `gzip` when the client accepts it and the body is ≥ 256 bytes; file upload/download under a sandboxed root |
| Operations | `/health`, Prometheus-style `/metrics`, graceful shutdown (stops accepting, drains in-flight work for up to 5 s) |
| Tooling | A load generator (`LoadTest`) and a 13-test suite with unit and real-socket integration tests |

## Run it
```bash
javac -d out $(find src -name '*.java')
java -cp out dev.stephenraj.http.TestRunner                     # 13 tests
java -cp out dev.stephenraj.http.App --port 8080 --threads 16   # or --virtual
curl -i localhost:8080/echo/hello
curl -i -H 'Accept-Encoding: gzip' --compressed localhost:8080/metrics
curl -i --data-binary @README.md localhost:8080/files/readme-copy.md
curl -i --path-as-is localhost:8080/files/../../etc/passwd        # -> 403
java -cp out dev.stephenraj.http.LoadTest localhost 8080 50 400 /health
```

## Endpoints
| Method | Path | Response |
|---|---|---|
| GET | `/` | banner |
| GET | `/health` | `OK` |
| GET | `/metrics` | request, connection and status counters |
| GET | `/echo/{text}` | the text |
| POST | `/echo` | the request body (useful for gzip tests) |
| GET / POST | `/files/{path}` | download / upload within the `--dir` root (default `public/`) |

## Benchmark (50 clients × 400 keep-alive requests, `/health`)
Measured on a 2-vCPU Linux container (same machine for client and server), so treat these as relative, not absolute:

| Mode | Requests | Errors | Throughput | p50 | p95 |
|---|---|---|---|---|---|
| Fixed pool, 16 threads | 20,000 | 0 | ~23.6k req/s | 0.32 ms | 1.83 ms |
| Fixed pool, 64 threads | 20,000 | 0 | ~16.1k req/s | 1.91 ms | 6.87 ms |
| Virtual threads | 20,000 | 0 | ~18.3k req/s | 0.07 ms | 10.12 ms |

**What this shows.** With blocking I/O, a keep-alive connection **holds its thread**. The 16-thread pool therefore serves only 16 clients at a time, and the other 34 wait in the accept queue. That wait is *not* in these per-request latencies, which is why the small pool looks fastest. 64 threads on 2 cores add context-switching cost. Virtual threads serve all 50 connections at once without sizing a pool. The right choice depends on how many idle keep-alive connections you expect.

## Design notes
See [`docs/design.md`](docs/design.md) for the request lifecycle, the concurrency model and the limits, and [`docs/interview-notes.md`](docs/interview-notes.md) for likely questions.

## Not implemented (yet)
TLS, chunked request bodies, HTTP/2, non-blocking NIO selector loop, request pipelining guarantees.

## License
[MIT](LICENSE)
