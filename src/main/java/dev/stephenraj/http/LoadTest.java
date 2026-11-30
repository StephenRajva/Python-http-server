package dev.stephenraj.http;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * A tiny load generator: C concurrent clients, each sending N GET requests over one keep-alive connection.
 * Usage: java -cp out dev.stephenraj.http.LoadTest [host] [port] [clients] [requestsPerClient] [path]
 */
public final class LoadTest {
    private LoadTest() {}

    public record Result(int requests, int errors, double seconds, double p50ms, double p95ms) {
        public double throughput() { return requests / seconds; }
    }

    public static Result run(String host, int port, int clients, int perClient, String path) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        try {
            List<Future<long[]>> futures = new ArrayList<>();
            long t0 = System.nanoTime();
            for (int c = 0; c < clients; c++) {
                futures.add(pool.submit(() -> client(host, port, perClient, path)));
            }
            List<Long> all = new ArrayList<>();
            int errors = 0;
            for (Future<long[]> f : futures) {
                for (long l : f.get()) { if (l < 0) errors++; else all.add(l); }
            }
            double secs = (System.nanoTime() - t0) / 1e9;
            Collections.sort(all);
            double p50 = all.isEmpty() ? Double.NaN : all.get(all.size() / 2) / 1e6;
            double p95 = all.isEmpty() ? Double.NaN : all.get(Math.min(all.size() - 1, (int) (all.size() * 0.95))) / 1e6;
            return new Result(clients * perClient, errors, secs, p50, p95);
        } finally {
            pool.shutdownNow(); // never leave non-daemon threads behind, even on failure
        }
    }

    /** One client: keeps a connection open and reconnects whenever the server answers "Connection: close". */
    private static long[] client(String host, int port, int perClient, String path) throws Exception {
        long[] lat = new long[perClient];
        byte[] req = ("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        Socket s = null;
        BufferedReader in = null;
        OutputStream out = null;
        try {
            for (int i = 0; i < perClient; i++) {
                if (s == null) {
                    s = new Socket(host, port);
                    s.setSoTimeout(10_000);
                    out = s.getOutputStream();
                    in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                }
                long start = System.nanoTime();
                out.write(req);
                out.flush();
                String status = in.readLine();
                if (status == null) { // server closed the connection: count an error and reconnect
                    lat[i] = -1;
                    s.close();
                    s = null;
                    continue;
                }
                int len = 0;
                boolean close = false;
                String line;
                while ((line = in.readLine()) != null && !line.isEmpty()) {
                    String lower = line.toLowerCase();
                    if (lower.startsWith("content-length:")) len = Integer.parseInt(line.substring(15).trim());
                    if (lower.startsWith("connection:") && lower.contains("close")) close = true;
                }
                for (int k = 0; k < len; k++) in.read();
                lat[i] = status.contains(" 200 ") ? System.nanoTime() - start : -1;
                if (close) {
                    s.close();
                    s = null;
                }
            }
        } finally {
            if (s != null) s.close();
        }
        return lat;
    }

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
        int clients = args.length > 2 ? Integer.parseInt(args[2]) : 50;
        int per = args.length > 3 ? Integer.parseInt(args[3]) : 200;
        String path = args.length > 4 ? args[4] : "/health";
        Result r = run(host, port, clients, per, path);
        System.out.printf("%d requests, %d errors, %.2f s, %.0f req/s, p50 %.2f ms, p95 %.2f ms%n",
                r.requests(), r.errors(), r.seconds(), r.throughput(), r.p50ms(), r.p95ms());
    }
}
