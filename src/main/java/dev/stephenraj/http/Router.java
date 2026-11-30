package dev.stephenraj.http;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Maps (method, path pattern) to handlers. Patterns are exact paths or prefixes ending in "/*". */
public final class Router {
    private record Route(String method, String pattern, Function<HttpRequest, HttpResponse> handler) {
        boolean matchesPath(String path) {
            return pattern.endsWith("/*") ? path.startsWith(pattern.substring(0, pattern.length() - 1)) : path.equals(pattern);
        }
    }

    private final List<Route> routes = new ArrayList<>();

    public Router add(String method, String pattern, Function<HttpRequest, HttpResponse> handler) {
        routes.add(new Route(method, pattern, handler));
        return this;
    }

    /** 404 if no pattern matches the path, 405 (with an Allow header) if the path exists for other methods. */
    public HttpResponse dispatch(HttpRequest req) {
        String path = req.path().split("\\?", 2)[0];
        List<String> allowed = new ArrayList<>();
        for (Route r : routes) {
            if (!r.matchesPath(path)) continue;
            String m = req.method().equals("HEAD") ? "GET" : req.method();
            if (r.method().equals(m)) return r.handler().apply(req);
            allowed.add(r.method());
        }
        if (allowed.isEmpty()) return HttpResponse.text(404, "Not found: " + path + "\n");
        return HttpResponse.text(405, "Method not allowed\n").header("Allow", String.join(", ", allowed));
    }
}
