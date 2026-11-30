# Design

## Request lifecycle
1. **Accept:** a dedicated `acceptor` thread blocks in `ServerSocket.accept()` and hands each socket to the executor.
2. **Read:** `HttpRequest.parse` reads byte by byte until the `\r\n\r\n` that ends the headers (a 4-state machine), capped at 8 KB. Then it reads exactly `Content-Length` bytes, capped at 1 MB.
3. **Route:** `Router.dispatch` strips the query string, finds a matching pattern, maps `HEAD` to `GET`, and returns 404 or 405 + `Allow`.
4. **Write:** `HttpResponse.write` optionally gzips, sets `Content-Length` and `Connection`, and writes status line, headers and body.
5. **Loop or close:** keep the connection while the client wants keep-alive, up to 1,000 requests, and until the socket has been idle for `idleTimeoutMs`.

## Concurrency
- *Fixed pool:* bounded threads, predictable memory, but one blocked thread per open connection (head-of-line waiting once the pool is full).
- *Virtual threads:* cheap blocking threads scheduled by the JVM on a few carrier threads, so a thread per connection is affordable even with thousands of idle keep-alive clients.
- Shared state is only the metrics: `LongAdder` (low contention under many writers) and `AtomicInteger`.

## Security choices
- Size limits on headers and body stop memory-exhaustion requests.
- Path traversal: resolve the name under the root, `normalize()`, and require `startsWith(root)`. `../`, nested escapes, absolute paths and NUL bytes are rejected.
- Errors never echo stack traces to clients; handler exceptions become a generic 500.
