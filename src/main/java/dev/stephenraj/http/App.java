package dev.stephenraj.http;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Wires the routes and starts the server: java -cp out dev.stephenraj.http.App [--port 8080] [--threads 16] [--virtual] [--dir public] */
public final class App {
    private App() {}

    public static Router routes(Path fileRoot, Metrics metrics) {
        Path root = fileRoot.toAbsolutePath().normalize();
        return new Router()
                .add("GET", "/", r -> HttpResponse.text(200, "java-http-server is running. Try /health, /echo/hello, /metrics, /files/<name>\n"))
                .add("GET", "/health", r -> HttpResponse.text(200, "OK\n"))
                .add("GET", "/metrics", r -> HttpResponse.text(200, metrics.render()))
                .add("GET", "/echo/*", r -> HttpResponse.text(200, r.path().substring("/echo/".length()) + "\n"))
                .add("POST", "/echo", r -> HttpResponse.of(200).header("Content-Type", "application/octet-stream").body(r.body()))
                .add("GET", "/files/*", r -> serveFile(root, r))
                .add("POST", "/files/*", r -> saveFile(root, r));
    }

    /** Resolves /files/<name> inside the root; anything that escapes it (../, absolute paths) is rejected. */
    static Path resolveSafe(Path root, String requestPath) {
        String name = requestPath.substring("/files/".length());
        if (name.isEmpty() || name.contains("\0")) return null;
        Path p = root.resolve(name).normalize();
        return p.startsWith(root) && !p.equals(root) ? p : null;
    }

    private static HttpResponse serveFile(Path root, HttpRequest r) {
        Path p = resolveSafe(root, r.path());
        if (p == null) return HttpResponse.text(403, "Forbidden\n");
        if (!Files.isRegularFile(p)) return HttpResponse.text(404, "No such file\n");
        try {
            String type = Files.probeContentType(p);
            return HttpResponse.of(200).header("Content-Type", type != null ? type : "application/octet-stream").body(Files.readAllBytes(p));
        } catch (IOException e) {
            return HttpResponse.text(500, "Could not read file\n");
        }
    }

    private static HttpResponse saveFile(Path root, HttpRequest r) {
        Path p = resolveSafe(root, r.path());
        if (p == null) return HttpResponse.text(403, "Forbidden\n");
        try {
            Files.createDirectories(p.getParent());
            Files.write(p, r.body());
            return HttpResponse.text(201, "Saved " + r.body().length + " bytes\n");
        } catch (IOException e) {
            return HttpResponse.text(500, "Could not save file\n");
        }
    }

    public static void main(String[] args) throws Exception {
        int port = 8080, threads = 16;
        boolean virtual = false;
        Path dir = Path.of("public");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                case "--virtual" -> virtual = true;
                case "--dir" -> dir = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        Metrics metrics = new Metrics();
        HttpServer server = new HttpServer(routes(dir, metrics), metrics, threads, virtual, 5000);
        int bound = server.start(port);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { server.close(); } catch (IOException ignored) { }
        }));
        System.out.printf("Listening on http://localhost:%d (%s, files from %s)%n", bound,
                virtual ? "virtual threads" : threads + " platform threads", dir.toAbsolutePath());
        System.out.println("Press Ctrl+C to stop");
    }
}
