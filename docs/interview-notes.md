# Interview notes

1. **Where does HTTP sit on TCP?** TCP gives a byte stream, not messages. The server finds message boundaries itself: the blank line ends the headers, and `Content-Length` says how many body bytes follow.
2. **How do you parse safely?** Cap header size (413), require `name: value` (400), lower-case header names, validate `Content-Length` (digits only, ≤ 1 MB), and reject versions you don't speak (505).
3. **Threads vs asyncio in Python?** Threads block in I/O calls, and the GIL lets only one run Python code at a time. asyncio multiplexes many connections on one thread by yielding at `await`. In my benchmark asyncio did ~19k req/s vs ~11.5k with 16 threads.
4. **When would threads win?** When handlers call blocking libraries (database drivers, file I/O) that you can't make async. In asyncio one blocking call freezes every client.
5. **Why does keep-alive matter for the threaded design?** An open connection pins a worker thread for its lifetime, so pool size = maximum concurrent connections.
6. **How is path traversal prevented?** Resolve the joined path and require `is_relative_to(root)`.
7. **How did you test it?** Pure-function unit tests for parsing, gzip and routing, plus a pytest fixture that starts each server mode on port 0. The same socket-level tests (keep-alive, gzip, uploads, traversal, 1,000 concurrent requests) run against both.
8. **Why did you rewrite it from Java?** To compare concurrency models across languages: Java 21 virtual threads vs Python's GIL and asyncio.
