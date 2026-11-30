package dev.stephenraj.http;

import static dev.stephenraj.http.TestRunner.check;
import static dev.stephenraj.http.TestRunner.equal;

import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

public final class RouterTest {
    private static HttpRequest req(String method, String path) {
        return new HttpRequest(method, path, "HTTP/1.1", new TreeMap<>(Map.of()), new byte[0]);
    }

    public static void testNotFoundMethodNotAllowedAndPrefix() {
        Router r = new Router()
                .add("GET", "/health", q -> HttpResponse.text(200, "ok"))
                .add("GET", "/echo/*", q -> HttpResponse.text(200, q.path()));
        equal(200, r.dispatch(req("GET", "/health")).status());
        equal(200, r.dispatch(req("GET", "/health?verbose=1")).status());
        equal(404, r.dispatch(req("GET", "/nope")).status());
        HttpResponse m = r.dispatch(req("DELETE", "/health"));
        equal(405, m.status());
        equal("GET", m.header("Allow"));
        equal(200, r.dispatch(req("GET", "/echo/a/b")).status());
        equal(200, r.dispatch(req("HEAD", "/health")).status());   // HEAD is served by the GET handler
    }

    public static void testPathTraversalIsBlocked() {
        Path root = Path.of("/srv/files").toAbsolutePath().normalize();
        check(App.resolveSafe(root, "/files/report.txt") != null, "plain file allowed");
        check(App.resolveSafe(root, "/files/sub/dir/a.txt") != null, "subfolder allowed");
        check(App.resolveSafe(root, "/files/../etc/passwd") == null, "../ escape blocked");
        check(App.resolveSafe(root, "/files/sub/../../x") == null, "nested escape blocked");
        check(App.resolveSafe(root, "/files//etc/passwd") == null, "absolute path blocked");
        check(App.resolveSafe(root, "/files/") == null, "empty name blocked");
    }
}
