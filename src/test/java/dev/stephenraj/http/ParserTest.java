package dev.stephenraj.http;

import static dev.stephenraj.http.TestRunner.check;
import static dev.stephenraj.http.TestRunner.equal;
import static dev.stephenraj.http.TestRunner.throwsStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class ParserTest {
    private static HttpRequest parse(String raw) throws IOException {
        return HttpRequest.parse(new ByteArrayInputStream(raw.getBytes(StandardCharsets.ISO_8859_1)));
    }

    public static void testParsesRequestLineAndCaseInsensitiveHeaders() throws IOException {
        HttpRequest r = parse("GET /echo/hi HTTP/1.1\r\nHost: x\r\nX-Custom-Header:  value \r\n\r\n");
        equal("GET", r.method());
        equal("/echo/hi", r.path());
        equal("value", r.header("x-custom-header"));
        equal("value", r.header("X-CUSTOM-HEADER"));
    }

    public static void testReadsBodyByContentLength() throws IOException {
        HttpRequest r = parse("POST /echo HTTP/1.1\r\nContent-Length: 5\r\n\r\nhelloEXTRA");
        equal("hello", new String(r.body(), StandardCharsets.UTF_8));
    }

    public static void testEmptyStreamMeansClientClosed() throws IOException {
        check(parse("") == null, "empty stream should return null");
    }

    public static void testMalformedInputs() {
        throwsStatus(400, () -> parse("GARBAGE\r\n\r\n"));
        throwsStatus(400, () -> parse("GET noslash HTTP/1.1\r\n\r\n"));
        throwsStatus(400, () -> parse("GET / HTTP/1.1\r\nNoColonHere\r\n\r\n"));
        throwsStatus(400, () -> parse("POST / HTTP/1.1\r\nContent-Length: abc\r\n\r\n"));
        throwsStatus(400, () -> parse("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nshort"));
        throwsStatus(400, () -> parse("GET / HTTP/1.1\r\nHost: x\r\n"));  // closed before blank line
        throwsStatus(505, () -> parse("GET / HTTP/2.0\r\n\r\n"));
        throwsStatus(501, () -> parse("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"));
    }

    public static void testSizeLimits() {
        String bigHeader = "GET / HTTP/1.1\r\nX: " + "a".repeat(HttpRequest.MAX_HEADER_BYTES) + "\r\n\r\n";
        throwsStatus(413, () -> parse(bigHeader));
        throwsStatus(413, () -> parse("POST / HTTP/1.1\r\nContent-Length: " + (HttpRequest.MAX_BODY_BYTES + 1) + "\r\n\r\n"));
    }

    public static void testKeepAliveRules() throws IOException {
        check(parse("GET / HTTP/1.1\r\n\r\n").keepAlive(), "HTTP/1.1 defaults to keep-alive");
        check(!parse("GET / HTTP/1.1\r\nConnection: close\r\n\r\n").keepAlive(), "Connection: close");
        check(!parse("GET / HTTP/1.0\r\n\r\n").keepAlive(), "HTTP/1.0 defaults to close");
        check(parse("GET / HTTP/1.0\r\nConnection: keep-alive\r\n\r\n").keepAlive(), "HTTP/1.0 opt-in keep-alive");
    }
}
