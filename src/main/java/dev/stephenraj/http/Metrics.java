package dev.stephenraj.http;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/** Thread-safe counters exposed at GET /metrics. */
public final class Metrics {
    final LongAdder requests = new LongAdder();
    final AtomicInteger activeConnections = new AtomicInteger();
    final LongAdder totalConnections = new LongAdder();
    private final Map<Integer, LongAdder> byStatus = new ConcurrentHashMap<>();

    void record(int status) {
        requests.increment();
        byStatus.computeIfAbsent(status, s -> new LongAdder()).increment();
    }

    public long requests() { return requests.sum(); }

    public String render() {
        StringBuilder sb = new StringBuilder();
        sb.append("requests_total ").append(requests.sum()).append('\n');
        sb.append("connections_total ").append(totalConnections.sum()).append('\n');
        sb.append("connections_active ").append(activeConnections.get()).append('\n');
        new TreeMap<>(byStatus).forEach((s, n) -> sb.append("responses_status_").append(s).append(' ').append(n.sum()).append('\n'));
        return sb.toString();
    }
}
