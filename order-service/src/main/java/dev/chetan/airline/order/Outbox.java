package dev.chetan.airline.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Messages are saved in the same transaction as the order they belong to, then sent to Kafka. A crash in between can
 * send one twice but never lose it. The advisory lock lets one instance publish at a time, which keeps them in order.
 */
@Component
class Outbox {

    private static final Logger log = LoggerFactory.getLogger(Outbox.class);
    private static final int BATCH = 200;
    private static final long LOCK_ID = 8_202_001L;

    private record Message(long id, String topic, String key, String payload, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final Traces traces;

    Outbox(JdbcClient jdbc, ObjectMapper json, KafkaTemplate<String, String> kafka, TransactionTemplate tx,
           Traces traces) {
        this.jdbc = jdbc;
        this.json = json;
        this.kafka = kafka;
        this.tx = tx;
        this.traces = traces;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void send(String topic, String key, Object payload) {
        try {
            jdbc.sql("INSERT INTO outbox_events (topic, message_key, payload, traceparent) VALUES (?, ?, ?, ?)")
                    .params(topic, key, json.writeValueAsString(payload), traces.current()).update();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Scheduled(fixedDelayString = "${orders.poll-interval}")
    void publish() {
        try {
            Integer sent;
            do {
                sent = tx.execute(s -> publishBatch());
            } while (sent != null && sent == BATCH);
        } catch (RuntimeException e) {
            log.warn("Could not publish messages, will try again: {}", e.toString());
        }
    }

    private int publishBatch() {
        if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(?)").param(LOCK_ID).query(Boolean.class).single()) {
            return 0;
        }
        List<Message> messages = jdbc.sql("""
                        SELECT id, topic, message_key, payload, traceparent FROM outbox_events
                        ORDER BY id LIMIT ?""")
                .param(BATCH)
                .query((rs, n) -> new Message(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)))
                .list();
        if (messages.isEmpty()) {
            return 0;
        }
        CompletableFuture<?>[] sends = messages.stream().map(this::toRecord).map(kafka::send)
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(sends).orTimeout(15, TimeUnit.SECONDS).join();
        jdbc.sql("DELETE FROM outbox_events WHERE id IN (:ids)")
                .param("ids", messages.stream().map(Message::id).toList()).update();
        return messages.size();
    }

    private ProducerRecord<String, String> toRecord(Message m) {
        ProducerRecord<String, String> record = new ProducerRecord<>(m.topic(), m.key(), m.payload());
        if (m.traceparent() != null) {
            record.headers().add("traceparent", m.traceparent().getBytes(StandardCharsets.US_ASCII));
        }
        return record;
    }
}
