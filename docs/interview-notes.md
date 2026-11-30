# Interview notes

1. **TCP vs UDP; where does HTTP sit?** HTTP/1.1 runs over a TCP stream. The server must find message boundaries itself (blank line, then `Content-Length`).
2. **How do you parse headers safely?** Cap the size (413), require `name: value` (400), store names lower-cased (they are case-insensitive), and never trust `Content-Length` blindly (negative or too large → 400/413).
3. **What is keep-alive and why does it matter for threading?** It reuses one TCP connection for many requests. With blocking I/O, that connection holds a thread for its whole life, hence fixed pool vs virtual threads.
4. **Thread pool size?** For CPU-bound work, about the number of cores. For blocking I/O, more, but each platform thread costs memory and context switches (see the 64-thread benchmark).
5. **How is path traversal prevented?** `root.resolve(name).normalize().startsWith(root)`.
6. **How did you test it?** Unit tests for the parser and router, plus integration tests that start the server on port 0 and send raw bytes over sockets (keep-alive, gzip, uploads, traversal, 1,000 concurrent requests on both executors).
7. **A bug you hit?** The load tester ignored `Connection: close` after the server's per-connection request cap, and an exception skipped `pool.shutdown()`, so stray non-daemon threads kept the JVM alive. Fixed with reconnect logic and `try/finally shutdownNow()`.
8. **What next?** An NIO selector event loop, TLS via `SSLServerSocket`, chunked encoding, and HTTP/2.
