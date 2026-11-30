package dev.stephenraj.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** A response builder that serialises to HTTP/1.1 on the wire. */
public final class HttpResponse {
    private static final Map<Integer, String> REASONS = Map.ofEntries(
            Map.entry(200, "OK"), Map.entry(201, "Created"), Map.entry(400, "Bad Request"),
            Map.entry(403, "Forbidden"), Map.entry(404, "Not Found"), Map.entry(405, "Method Not Allowed"),
            Map.entry(413, "Content Too Large"), Map.entry(500, "Internal Server Error"),
            Map.entry(501, "Not Implemented"), Map.entry(505, "HTTP Version Not Supported"));
    static final int GZIP_MIN_BYTES = 256;

    private final int status;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private byte[] body = new byte[0];

    private HttpResponse(int status) { this.status = status; }

    public static HttpResponse of(int status) { return new HttpResponse(status); }

    public static HttpResponse text(int status, String text) {
        return of(status).header("Content-Type", "text/plain; charset=utf-8").body(text.getBytes(StandardCharsets.UTF_8));
    }

    public HttpResponse header(String name, String value) { headers.put(name, value); return this; }
    public HttpResponse body(byte[] bytes) { this.body = bytes; return this; }
    public int status() { return status; }
    public byte[] body() { return body; }
    public String header(String name) { return headers.get(name); }

    /** Writes status line, headers and body; gzips the body when the client accepts it and it is worth it. */
    public void write(OutputStream out, boolean acceptsGzip, boolean keepAlive, boolean headRequest) throws IOException {
        byte[] payload = body;
        if (acceptsGzip && payload.length >= GZIP_MIN_BYTES) {
            ByteArrayOutputStream z = new ByteArrayOutputStream();
            try (GZIPOutputStream g = new GZIPOutputStream(z)) { g.write(payload); }
            payload = z.toByteArray();
            headers.put("Content-Encoding", "gzip");
        }
        headers.put("Content-Length", Integer.toString(payload.length));
        headers.put("Connection", keepAlive ? "keep-alive" : "close");
        headers.putIfAbsent("Server", "java-http-server/1.0");
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(status).append(' ').append(REASONS.getOrDefault(status, "Unknown")).append("\r\n");
        headers.forEach((k, v) -> sb.append(k).append(": ").append(v).append("\r\n"));
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!headRequest) out.write(payload);
        out.flush();
    }
}
