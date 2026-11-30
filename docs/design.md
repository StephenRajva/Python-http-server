# Design

## Request lifecycle
1. **Accept:** threaded mode runs an `acceptor` thread on a listening socket (0.5 s timeout so it notices shutdown) and submits each connection to the pool. Async mode uses `asyncio.start_server`, which calls `_handle` as a coroutine per connection.
2. **Read headers:** read until the blank line (`\r\n\r\n`), capped at 8 KB → 413. Threaded mode reads line by line from `socket.makefile`; async mode uses `StreamReader.readuntil` with a buffer limit.
3. **Parse:** `protocol.parse_head` is a pure function (easy to unit-test). It validates the request line and version and stores header names lower-cased. `body_length` validates `Content-Length` (≤ 1 MB) and rejects chunked bodies.
4. **Route:** `Router.dispatch` strips the query string, maps `HEAD` to `GET`, and returns 404 or 405 + `Allow`.
5. **Respond:** `Response.to_bytes` optionally gzips and sets `Content-Length` and `Connection`.
6. **Loop or close:** stay while the client wants keep-alive, up to 1,000 requests, and until the connection is idle past the timeout.

## Concurrency models
| | Threaded | asyncio |
|---|---|---|
| Unit of work | OS thread from a fixed pool | coroutine on one event-loop thread |
| Waiting on I/O | thread blocks | coroutine yields at `await` |
| Many idle keep-alive clients | each holds a thread, so the pool size caps concurrent connections | cheap: coroutines cost a few KB |
| Blocking handler code | fine, it blocks only one thread | stalls *every* connection; use `run_in_executor` |
| Python GIL | threads take turns, so more threads ≠ more CPU | single thread, no contention |

## Security choices
- Size limits on headers and body stop memory-exhaustion requests.
- Path traversal: `(root / name).resolve()` must stay inside `root` (`Path.is_relative_to`). `../`, absolute paths, empty names and NUL bytes are rejected. `resolve()` also follows symlinks before the check.
- Handler exceptions become a generic 500; stack traces go to the log, never to the client.
