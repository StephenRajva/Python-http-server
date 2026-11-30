package dev.stephenraj.http;

import static dev.stephenraj.http.TestRunner.check;
import static dev.stephenraj.http.TestRunner.equal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Starts a real server on a free port and talks raw HTTP to it over sockets. */
public final class ServerIntegrationTest {
    record Resp(int status, Map<String, String> headers, byte[] body) {
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    private static Resp read(InputStream in, boolean head) throws IOException {
        DataInputStream d = new DataInputStream(in);
        String status = line(d);
        Map<String, String> h = new LinkedHashMap<>();
        String l;
        while (!(l = line(d)).isEmpty()) {
            int c = l.indexOf(':');
            h.put(l.substring(0, c).toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
        }
        byte[] body = new byte[head ? 0 : Integer.parseInt(h.getOrDefault("content-length", "0"))];
        d.readFully(body);
        return new Resp(Integer.parseInt(status.split(" ")[1]), h, body);
    }

    private static String line(DataInputStream d) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = d.read()) != -1 && c != '\n') if (c != '\r') b.write(c);
        return b.toString(StandardCharsets.ISO_8859_1);
    }

    private static Resp send(int port, String raw) throws IOException {
        try (Socket s = new Socket("localhost", port)) {
            s.getOutputStream().write(raw.getBytes(StandardCharsets.ISO_8859_1));
            return read(s.getInputStream(), raw.startsWith("HEAD"));
        }
    }

    private interface Body { void run(int port, Metrics metrics, Path dir) throws Exception; }

    private static void withServer(boolean virtual, Body body) throws Exception {
        Path dir = Files.createTempDirectory("jhs");
        Metrics metrics = new Metrics();
        try (HttpServer server = new HttpServer(App.routes(dir, metrics), metrics, 8, virtual, 2000)) {
            body.run(server.start(0), metrics, dir);
        }
    }

    public static void testBasicRoutesAndErrors() throws Exception {
        withServer(false, (port, m, dir) -> {
            Resp ok = send(port, "GET /health HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
            equal(200, ok.status());
            equal("OK\n", ok.text());
            equal(404, send(port, "GET /missing HTTP/1.1\r\nConnection: close\r\n\r\n").status());
            Resp m405 = send(port, "DELETE /health HTTP/1.1\r\nConnection: close\r\n\r\n");
            equal(405, m405.status());
            equal("GET", m405.headers().get("allow"));
            equal(400, send(port, "NONSENSE\r\n\r\n").status());
            equal("hello", send(port, "GET /echo/hello HTTP/1.1\r\nConnection: close\r\n\r\n").text().trim());
            Resp head = send(port, "HEAD /health HTTP/1.1\r\nConnection: close\r\n\r\n");
            equal(200, head.status());
            equal("3", head.headers().get("content-length"));   // length of "OK\n", body omitted
        });
    }

    public static void testKeepAliveServesSeveralRequestsOnOneConnection() throws Exception {
        withServer(false, (port, m, dir) -> {
            try (Socket s = new Socket("localhost", port)) {
                OutputStream out = s.getOutputStream();
                InputStream in = s.getInputStream();
                for (int i = 0; i < 3; i++) {
                    out.write(("GET /echo/" + i + " HTTP/1.1\r\nHost: x\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    Resp r = read(in, false);
                    equal(i + "\n", r.text());
                    equal("keep-alive", r.headers().get("connection"));
                }
            }
            equal(1L, m.totalConnections.sum());
        });
    }

    public static void testGzipForLargeBodies() throws Exception {
        withServer(false, (port, m, dir) -> {
            String payload = "telemetry-sample;".repeat(100);
            Resp r = send(port, "POST /echo HTTP/1.1\r\nAccept-Encoding: gzip\r\nConnection: close\r\nContent-Length: "
                    + payload.length() + "\r\n\r\n" + payload);
            equal("gzip", r.headers().get("content-encoding"));
            check(r.body().length < payload.length(), "compressed body should be smaller");
            byte[] plain = new GZIPInputStream(new ByteArrayInputStream(r.body())).readAllBytes();
            equal(payload, new String(plain, StandardCharsets.UTF_8));
        });
    }

    public static void testFileUploadDownloadAndTraversal() throws Exception {
        withServer(false, (port, m, dir) -> {
            Resp up = send(port, "POST /files/notes/a.txt HTTP/1.1\r\nConnection: close\r\nContent-Length: 5\r\n\r\nhello");
            equal(201, up.status());
            equal("hello", Files.readString(dir.resolve("notes/a.txt")));
            equal("hello", send(port, "GET /files/notes/a.txt HTTP/1.1\r\nConnection: close\r\n\r\n").text());
            equal(403, send(port, "GET /files/../../etc/passwd HTTP/1.1\r\nConnection: close\r\n\r\n").status());
            equal(404, send(port, "GET /files/none.txt HTTP/1.1\r\nConnection: close\r\n\r\n").status());
        });
    }

    public static void testConcurrentClientsPlatformAndVirtualThreads() throws Exception {
        for (boolean virtual : new boolean[] {false, true}) {
            withServer(virtual, (port, m, dir) -> {
                LoadTest.Result r = LoadTest.run("localhost", port, 20, 50, "/health");
                equal(0, r.errors());
                equal(1000, r.requests());
                check(m.requests() >= 1000, "metrics should count every request");
            });
        }
    }
}
