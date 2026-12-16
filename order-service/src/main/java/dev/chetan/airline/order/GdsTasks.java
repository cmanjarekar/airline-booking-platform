package dev.chetan.airline.order;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
class GdsTasks {

    enum Kind {
        BOOK, RELEASE
    }

    record Task(long id, UUID orderId, Kind kind, String gdsReference, int attempts, Instant createdAt,
                String traceparent) {
    }

    private final JdbcClient jdbc;
    private final Traces traces;

    GdsTasks(JdbcClient jdbc, Traces traces) {
        this.jdbc = jdbc;
        this.traces = traces;
    }

    void add(UUID orderId, Kind kind, String gdsReference) {
        jdbc.sql("INSERT INTO gds_tasks (order_id, kind, gds_reference, traceparent) VALUES (?, ?, ?, ?)")
                .params(orderId, kind.name(), gdsReference, traces.current()).update();
    }

    /**
     * Takes tasks that are due and hides them from other workers for the length of the lease. If this instance dies,
     * they simply become due again. SKIP LOCKED lets several instances share the table without waiting for each other.
     */
    List<Task> claim(int limit, Duration lease) {
        return jdbc.sql("""
                        UPDATE gds_tasks SET attempts = attempts + 1,
                            next_attempt_at = now() + make_interval(secs => ?)
                        WHERE id IN (SELECT id FROM gds_tasks WHERE next_attempt_at <= now()
                                     ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
                        RETURNING id, order_id, kind, gds_reference, attempts, created_at, traceparent""")
                .params((double) lease.toSeconds(), limit)
                .query((rs, n) -> new Task(rs.getLong(1), rs.getObject(2, UUID.class), Kind.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getInt(5), rs.getTimestamp(6).toInstant(), rs.getString(7)))
                .list();
    }

    void retryIn(long taskId, Duration delay) {
        jdbc.sql("UPDATE gds_tasks SET next_attempt_at = now() + make_interval(secs => ?) WHERE id = ?")
                .params(delay.toMillis() / 1000.0, taskId).update();
    }

    void remove(long taskId) {
        jdbc.sql("DELETE FROM gds_tasks WHERE id = ?").param(taskId).update();
    }
}
