package dev.chetan.airline.payment;

import java.util.UUID;

/** This service's own copy of the contract it shares with the order service. */
final class PaymentMessages {

    static final String REQUESTED = "payments.requested";
    static final String COMPLETED = "payments.completed";

    enum Kind {
        CHARGE, REFUND
    }

    enum Outcome {
        AUTHORISED, DECLINED, REFUNDED
    }

    /** paymentToken stands for a card that a payment provider has stored. Card numbers never reach this system. */
    record Requested(UUID paymentId, String orderReference, Kind kind, long amountMinor, String currency,
                     String paymentToken) {
    }

    record Completed(UUID paymentId, String orderReference, Kind kind, long amountMinor, Outcome outcome) {
    }

    private PaymentMessages() {
    }
}
