package dev.stephenraj.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** An immutable HTTP/1.1 request parsed from a raw socket stream. */
public final class HttpRequest {
    public static final int MAX_HEADER_BYTES = 8 * 1024;
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    private final String method;
    private final String path;
    private final String version;
    private final Map<String, String> headers;
    private final byte[] body;

    HttpRequest(String method, String path, String version, Map<String, String> headers, byte[] body) {
        this.method = method;
        this.path = path;
        this.version = version;
        this.headers = Collections.unmodifiableMap(headers);
        this.body = body;
    }

    public String method() { return method; }
    public String path() { return path; }
    public String version() { return version; }
    public byte[] body() { return body; }

    /** Header lookup is case-insensitive, as RFC 9110 requires. */
    public String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }

    public boolean keepAlive() {
        String c = header("connection");
        if ("HTTP/1.0".equals(version)) return c != null && c.equalsIgnoreCase("keep-alive");
        return c == null || !c.equalsIgnoreCase("close");
    }

    /**
     * Parses one request. Returns null if the peer closed the connection before sending anything
     * (normal end of a keep-alive connection).
     *
     * @throws HttpException 400 for malformed input, 413 for oversized headers/body, 505 for other versions
     */
    public static HttpRequest parse(InputStream in) throws IOException {
        String head = readHead(in);
        if (head == null) return null;
        String[] lines = head.split("\r\n");
        String[] start = lines[0].split(" ");
        if (start.length != 3 || start[0].isEmpty() || !start[1].startsWith("/")) {
            throw new HttpException(400, "Malformed request line");
        }
        if (!start[2].equals("HTTP/1.1") && !start[2].equals("HTTP/1.0")) {
            throw new HttpException(505, "HTTP version not supported");
        }
        Map<String, String> headers = new TreeMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) throw new HttpException(400, "Malformed header");
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        byte[] body = new byte[0];
        String len = headers.get("content-length");
        if (len != null) {
            int n;
            try {
                n = Integer.parseInt(len);
            } catch (NumberFormatException e) {
                throw new HttpException(400, "Invalid Content-Length");
            }
            if (n < 0) throw new HttpException(400, "Invalid Content-Length");
            if (n > MAX_BODY_BYTES) throw new HttpException(413, "Body too large");
            body = in.readNBytes(n);
            if (body.length != n) throw new HttpException(400, "Body shorter than Content-Length");
        } else if (headers.containsKey("transfer-encoding")) {
            throw new HttpException(501, "Chunked request bodies are not supported");
        }
        return new HttpRequest(start[0], start[1], start[2], headers, body);
    }

    /** Reads bytes up to the blank line that ends the headers. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b, state = 0; // counts the \r\n\r\n sequence
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > MAX_HEADER_BYTES) throw new HttpException(413, "Headers too large");
            state = switch (state) {
                case 0, 2 -> b == '\r' ? state + 1 : 0;
                case 1, 3 -> b == '\n' ? state + 1 : (b == '\r' ? 1 : 0);
                default -> 0;
            };
            if (state == 4) {
                String s = buf.toString(StandardCharsets.ISO_8859_1);
                return s.substring(0, s.length() - 4);
            }
        }
        if (buf.size() == 0) return null;
        throw new HttpException(400, "Connection closed mid-request");
    }
}
