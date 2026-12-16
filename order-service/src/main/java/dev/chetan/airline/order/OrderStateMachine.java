package dev.chetan.airline.order;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

import static dev.chetan.airline.order.OrderEvent.CANCEL_REQUESTED;
import static dev.chetan.airline.order.OrderEvent.CHANGE_REQUESTED_WITHOUT_PAYMENT;
import static dev.chetan.airline.order.OrderEvent.CHANGE_REQUESTED_WITH_PAYMENT;
import static dev.chetan.airline.order.OrderEvent.PAYMENT_AUTHORISED;
import static dev.chetan.airline.order.OrderEvent.PAYMENT_DECLINED;
import static dev.chetan.airline.order.OrderEvent.SEATS_RELEASED;
import static dev.chetan.airline.order.OrderEvent.TICKETING_FAILED;
import static dev.chetan.airline.order.OrderEvent.TICKETS_ISSUED;
import static dev.chetan.airline.order.OrderState.AWAITING_PAYMENT;
import static dev.chetan.airline.order.OrderState.CANCELLED;
import static dev.chetan.airline.order.OrderState.CANCELLING;
import static dev.chetan.airline.order.OrderState.CHANGE_AWAITING_PAYMENT;
import static dev.chetan.airline.order.OrderState.CHANGE_TICKETING;
import static dev.chetan.airline.order.OrderState.CONFIRMED;
import static dev.chetan.airline.order.OrderState.FAILED;
import static dev.chetan.airline.order.OrderState.TICKETING;

/**
 * Every move an order can make, in one table. Anything not listed is not allowed. It is written by hand rather than
 * with Spring State Machine because the state already lives in the database, and a lookup table is all that is missing.
 */
final class OrderStateMachine {

    private static final Map<OrderState, Map<OrderEvent, OrderState>> TRANSITIONS = new EnumMap<>(OrderState.class);

    static {
        on(AWAITING_PAYMENT, PAYMENT_AUTHORISED, TICKETING);
        on(AWAITING_PAYMENT, PAYMENT_DECLINED, FAILED);

        on(TICKETING, TICKETS_ISSUED, CONFIRMED);
        on(TICKETING, TICKETING_FAILED, FAILED);

        on(CONFIRMED, CHANGE_REQUESTED_WITH_PAYMENT, CHANGE_AWAITING_PAYMENT);
        on(CONFIRMED, CHANGE_REQUESTED_WITHOUT_PAYMENT, CHANGE_TICKETING);
        on(CONFIRMED, CANCEL_REQUESTED, CANCELLING);

        // When a change fails, the customer keeps the flight they had.
        on(CHANGE_AWAITING_PAYMENT, PAYMENT_AUTHORISED, CHANGE_TICKETING);
        on(CHANGE_AWAITING_PAYMENT, PAYMENT_DECLINED, CONFIRMED);
        on(CHANGE_TICKETING, TICKETS_ISSUED, CONFIRMED);
        on(CHANGE_TICKETING, TICKETING_FAILED, CONFIRMED);

        on(CANCELLING, SEATS_RELEASED, CANCELLED);
    }

    private OrderStateMachine() {
    }

    static Optional<OrderState> next(OrderState from, OrderEvent event) {
        return Optional.ofNullable(TRANSITIONS.getOrDefault(from, Map.of()).get(event));
    }

    private static void on(OrderState from, OrderEvent event, OrderState to) {
        TRANSITIONS.computeIfAbsent(from, s -> new EnumMap<>(OrderEvent.class)).put(event, to);
    }
}
