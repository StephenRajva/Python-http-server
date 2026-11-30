package dev.stephenraj.http;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * A blocking-I/O HTTP/1.1 server built directly on java.net sockets.
 * One task per connection runs on either a fixed thread pool (platform threads) or virtual threads.
 * Supports persistent (keep-alive) connections, idle timeouts and graceful shutdown.
 */
public final class HttpServer implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(HttpServer.class.getName());

    private final Router router;
    private final Metrics metrics;
    private final ExecutorService workers;
    private final int idleTimeoutMs;
    private final int maxRequestsPerConnection;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    public HttpServer(Router router, Metrics metrics, int poolSize, boolean virtualThreads, int idleTimeoutMs) {
        this.router = router;
        this.metrics = metrics;
        this.workers = virtualThreads ? Executors.newVirtualThreadPerTaskExecutor() : Executors.newFixedThreadPool(poolSize);
        this.idleTimeoutMs = idleTimeoutMs;
        this.maxRequestsPerConnection = 1000; // same default as nginx keepalive_requests
    }

    /** Binds (port 0 = any free port) and starts accepting on a background thread. Returns the bound port. */
    public int start(int port) throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port), 128);
        running = true;
        acceptThread = new Thread(this::acceptLoop, "acceptor");
        acceptThread.start();
        return serverSocket.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                metrics.totalConnections.increment();
                workers.execute(() -> handle(s));
            } catch (SocketException e) {
                if (running) LOG.warning("accept failed: " + e.getMessage());
            } catch (IOException e) {
                LOG.warning("accept failed: " + e.getMessage());
            }
        }
    }

    /** Serves requests on one connection until the client closes, asks to close, idles out or hits the limit. */
    private void handle(Socket socket) {
        metrics.activeConnections.incrementAndGet();
        try (socket; InputStream in = new BufferedInputStream(socket.getInputStream());
             OutputStream out = new BufferedOutputStream(socket.getOutputStream())) {
            socket.setSoTimeout(idleTimeoutMs);
            for (int served = 0; served < maxRequestsPerConnection; served++) {
                HttpRequest req;
                try {
                    req = HttpRequest.parse(in);
                } catch (HttpException e) {
                    HttpResponse.text(e.status(), e.getMessage() + "\n").write(out, false, false, false);
                    metrics.record(e.status());
                    return;
                }
                if (req == null) return; // client closed the connection
                HttpResponse resp;
                try {
                    resp = router.dispatch(req);
                } catch (RuntimeException e) {
                    LOG.warning("handler error: " + e);
                    resp = HttpResponse.text(500, "Internal server error\n");
                }
                boolean keepAlive = req.keepAlive() && served + 1 < maxRequestsPerConnection && running;
                String ae = req.header("accept-encoding");
                resp.write(out, ae != null && ae.contains("gzip"), keepAlive, req.method().equals("HEAD"));
                metrics.record(resp.status());
                if (!keepAlive) return;
            }
        } catch (SocketTimeoutException e) {
            // idle keep-alive connection: close quietly
        } catch (IOException e) {
            LOG.fine("connection error: " + e.getMessage());
        } finally {
            metrics.activeConnections.decrementAndGet();
        }
    }

    /** Stops accepting, lets in-flight requests finish (up to 5 s), then closes. */
    @Override
    public void close() throws IOException {
        running = false;
        if (serverSocket != null) serverSocket.close();
        workers.shutdown();
        try {
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) workers.shutdownNow();
            if (acceptThread != null) acceptThread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
