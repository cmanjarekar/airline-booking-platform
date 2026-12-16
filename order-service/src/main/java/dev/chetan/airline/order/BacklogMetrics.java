package dev.chetan.airline.order;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How much work is waiting. Both numbers should return to about zero; one that keeps growing needs attention. */
@Component
class BacklogMetrics implements MeterBinder {

    private final JdbcClient jdbc;

    BacklogMetrics(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("orders.gds.tasks.waiting", () -> count("SELECT count(*) FROM gds_tasks")).register(registry);
        Gauge.builder("orders.outbox.waiting", () -> count("SELECT count(*) FROM outbox_events")).register(registry);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
