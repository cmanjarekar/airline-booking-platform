package dev.chetan.airline.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** The messages exchanged with the payment service. */
@Component
class Payments {

    static final String REQUESTED = "payments.requested";
    static final String COMPLETED = "payments.completed";

    enum Kind {
        CHARGE, REFUND
    }

    enum Outcome {
        AUTHORISED, DECLINED, REFUNDED
    }

    record Requested(UUID paymentId, String orderReference, Kind kind, long amountMinor, String currency,
                     String paymentToken) {
    }

    record Completed(UUID paymentId, String orderReference, Kind kind, long amountMinor, Outcome outcome) {
    }

    private final OrderService orders;
    private final ObjectMapper json;

    Payments(OrderService orders, ObjectMapper json) {
        this.orders = orders;
        this.json = json;
    }

    @KafkaListener(topics = COMPLETED)
    void completed(String message) throws JsonProcessingException {
        orders.paymentCompleted(json.readValue(message, Completed.class));
    }
}
