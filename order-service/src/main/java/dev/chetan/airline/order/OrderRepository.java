package dev.chetan.airline.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class OrderRepository {

    record HistoryEntry(OrderState state, String detail, Instant at) {
    }

    private static final TypeReference<List<Passenger>> PASSENGERS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };
    private static final TypeReference<Offer> OFFER = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    OrderRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private final RowMapper<Order> mapper = (rs, n) -> {
        Order o = new Order();
        o.id = rs.getObject("id", UUID.class);
        o.reference = rs.getString("reference");
        o.idempotencyKey = rs.getString("idempotency_key");
        o.requestHash = rs.getString("request_hash");
        o.state = OrderState.valueOf(rs.getString("state"));
        o.itinerary = read(rs.getString("itinerary"), OFFER);
        o.passengers = read(rs.getString("passengers"), PASSENGERS);
        o.paymentToken = rs.getString("payment_token");
        o.paidMinor = rs.getLong("paid_minor");
        o.pnr = rs.getString("pnr");
        o.ticketNumbers = read(rs.getString("ticket_numbers"), STRINGS);
        o.message = rs.getString("message");
        o.bookingNumber = rs.getInt("booking_number");
        o.latestAttempt = rs.getInt("latest_attempt");
        o.pendingItinerary = read(rs.getString("pending_itinerary"), OFFER);
        o.pendingPaymentId = rs.getObject("pending_payment_id", UUID.class);
        o.pendingAmountMinor = rs.getLong("pending_amount_minor");
        o.createdAt = rs.getTimestamp("created_at").toInstant();
        return o;
    };

    /** Returns false if the idempotency key has been used. Waits if another request is using it right now. */
    boolean insert(Order o) {
        return jdbc.sql("""
                        INSERT INTO orders (id, reference, idempotency_key, request_hash, state, itinerary, passengers,
                            payment_token, pending_payment_id, pending_amount_minor)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (idempotency_key) DO NOTHING""")
                .params(o.id, o.reference, o.idempotencyKey, o.requestHash, o.state.name(), write(o.itinerary),
                        write(o.passengers), o.paymentToken, o.pendingPaymentId, o.pendingAmountMinor)
                .update() == 1;
    }

    void update(Order o) {
        jdbc.sql("""
                        UPDATE orders SET state = ?, itinerary = ?, paid_minor = ?, pnr = ?, ticket_numbers = ?,
                            message = ?, booking_number = ?, latest_attempt = ?, pending_itinerary = ?,
                            pending_payment_id = ?, pending_amount_minor = ?, updated_at = now()
                        WHERE id = ?""")
                .params(o.state.name(), write(o.itinerary), o.paidMinor, o.pnr, write(o.ticketNumbers), o.message,
                        o.bookingNumber, o.latestAttempt, o.pendingItinerary == null ? null : write(o.pendingItinerary),
                        o.pendingPaymentId, o.pendingAmountMinor, o.id)
                .update();
    }

    void addHistory(UUID orderId, OrderState state, String detail) {
        jdbc.sql("INSERT INTO order_history (order_id, state, detail) VALUES (?, ?, ?)")
                .params(orderId, state.name(), detail).update();
    }

    List<HistoryEntry> history(UUID orderId) {
        return jdbc.sql("SELECT state, detail, created_at FROM order_history WHERE order_id = ? ORDER BY id")
                .param(orderId)
                .query((rs, n) -> new HistoryEntry(OrderState.valueOf(rs.getString(1)), rs.getString(2),
                        rs.getTimestamp(3).toInstant()))
                .list();
    }

    Optional<Order> findByIdempotencyKey(String key) {
        return jdbc.sql("SELECT * FROM orders WHERE idempotency_key = ?").param(key).query(mapper).optional();
    }

    Optional<Order> find(String reference) {
        return jdbc.sql("SELECT * FROM orders WHERE reference = ?").param(reference).query(mapper).optional();
    }

    Optional<Order> find(UUID id) {
        return jdbc.sql("SELECT * FROM orders WHERE id = ?").param(id).query(mapper).optional();
    }

    Optional<Order> lock(String reference) {
        return jdbc.sql("SELECT * FROM orders WHERE reference = ? FOR UPDATE").param(reference)
                .query(mapper).optional();
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return value == null ? null : json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
