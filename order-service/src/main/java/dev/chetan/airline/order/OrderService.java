package dev.chetan.airline.order;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Moves orders through {@link OrderStateMachine}. Every method is one database transaction: lock the order, check the
 * move is allowed, save the new state, and queue whatever has to happen next (a payment message or a GDS task).
 *
 * <p>Results may arrive twice or late. A result that does not fit the order's current state is ignored.
 */
@Service
class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O or 1/I to misread
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrderRepository repository;
    private final GdsTasks gdsTasks;
    private final Outbox outbox;
    private final MeterRegistry metrics;

    OrderService(OrderRepository repository, GdsTasks gdsTasks, Outbox outbox, MeterRegistry metrics) {
        this.repository = repository;
        this.gdsTasks = gdsTasks;
        this.outbox = outbox;
        this.metrics = metrics;
    }

    // --- what customers ask for ---

    /** Empty if another request with the same idempotency key got there first. */
    @Transactional
    public Optional<Order> create(String idempotencyKey, String requestHash, Offer offer, List<Passenger> passengers,
                                  String paymentToken) {
        Order order = new Order();
        order.id = UUID.randomUUID();
        order.reference = newReference();
        order.idempotencyKey = idempotencyKey;
        order.requestHash = requestHash;
        order.state = OrderState.AWAITING_PAYMENT;
        order.itinerary = offer;
        order.passengers = passengers;
        order.paymentToken = paymentToken;
        order.pendingPaymentId = UUID.randomUUID();
        order.pendingAmountMinor = offer.totalMinor();
        if (!repository.insert(order)) {
            return Optional.empty();
        }
        repository.addHistory(order.id, order.state, "Order created for " + offer.describe());
        requestPayment(order, order.pendingPaymentId, Payments.Kind.CHARGE, order.pendingAmountMinor);
        count(order.state);
        return repository.find(order.id);
    }

    @Transactional
    public Order change(String reference, Offer wanted) {
        Order order = lock(reference);
        requireNotDeparted(order);
        if (wanted.passengers() != order.passengers.size()) {
            throw Problem.of(HttpStatus.UNPROCESSABLE_ENTITY, "The offer is for a different number of passengers");
        }
        long cost = FareBrand.costOfChange(order.itinerary, wanted);
        OrderEvent event = cost > 0
                ? OrderEvent.CHANGE_REQUESTED_WITH_PAYMENT : OrderEvent.CHANGE_REQUESTED_WITHOUT_PAYMENT;
        requireAllowed(order, event);
        order.pendingItinerary = wanted;
        order.pendingAmountMinor = cost;
        order.latestAttempt++;
        order.message = null;
        if (cost > 0) {
            order.pendingPaymentId = UUID.randomUUID();
            requestPayment(order, order.pendingPaymentId, Payments.Kind.CHARGE, cost);
        } else {
            gdsTasks.add(order.id, GdsTasks.Kind.BOOK, order.attemptedGdsReference());
        }
        return move(order, event, "Change to " + wanted.describe() + " requested");
    }

    @Transactional
    public Order cancel(String reference) {
        Order order = lock(reference);
        requireNotDeparted(order);
        requireAllowed(order, OrderEvent.CANCEL_REQUESTED);
        order.message = null;
        gdsTasks.add(order.id, GdsTasks.Kind.RELEASE, order.currentGdsReference());
        return move(order, OrderEvent.CANCEL_REQUESTED, "Cancellation requested");
    }

    // --- what other systems report back ---

    @Transactional
    public void paymentCompleted(Payments.Completed payment) {
        Order order = lock(payment.orderReference());
        if (payment.kind() == Payments.Kind.REFUND) {
            return; // nothing waits for a refund
        }
        OrderEvent event = payment.outcome() == Payments.Outcome.AUTHORISED
                ? OrderEvent.PAYMENT_AUTHORISED : OrderEvent.PAYMENT_DECLINED;
        if (!payment.paymentId().equals(order.pendingPaymentId) || !allowed(order, event)) {
            log.info("Ignoring a repeated payment result for {}", order.reference);
            return;
        }
        order.pendingPaymentId = null;
        if (event == OrderEvent.PAYMENT_AUTHORISED) {
            order.paidMinor += payment.amountMinor();
            gdsTasks.add(order.id, GdsTasks.Kind.BOOK, order.attemptedGdsReference());
            move(order, event, "Payment taken, issuing tickets");
        } else {
            order.clearPending();
            order.message = "The payment was declined";
            move(order, event, order.message);
        }
    }

    @Transactional
    public void ticketsIssued(GdsTasks.Task task, String pnr, List<String> ticketNumbers) {
        Order order = lockFor(task);
        gdsTasks.remove(task.id());
        if (!isCurrentAttempt(order, task) || !allowed(order, OrderEvent.TICKETS_ISSUED)) {
            return;
        }
        boolean isChange = order.pendingItinerary != null;
        if (isChange) {
            gdsTasks.add(order.id, GdsTasks.Kind.RELEASE, order.currentGdsReference()); // the old flight
            order.itinerary = order.pendingItinerary;
            order.bookingNumber = order.latestAttempt;
            if (order.pendingAmountMinor < 0) {
                refund(order, -order.pendingAmountMinor);
            }
        } else {
            metrics.timer("orders.time.to.confirm").record(Duration.between(order.createdAt, Instant.now()));
        }
        order.pnr = pnr;
        order.ticketNumbers = ticketNumbers;
        order.clearPending();
        move(order, OrderEvent.TICKETS_ISSUED, "Tickets issued for " + order.itinerary.describe());
    }

    @Transactional
    public void ticketingFailed(GdsTasks.Task task, String reason) {
        Order order = lockFor(task);
        gdsTasks.remove(task.id());
        if (!isCurrentAttempt(order, task) || !allowed(order, OrderEvent.TICKETING_FAILED)) {
            return;
        }
        // An attempt that timed out may have worked at the GDS, so release it in any case.
        gdsTasks.add(order.id, GdsTasks.Kind.RELEASE, order.attemptedGdsReference());
        if (order.pendingAmountMinor > 0) {
            refund(order, order.pendingAmountMinor);
        }
        boolean isChange = order.pendingItinerary != null;
        order.clearPending();
        order.message = reason + (isChange ? ". Your original flight is unchanged" : ". Your payment is being refunded");
        move(order, OrderEvent.TICKETING_FAILED, order.message);
    }

    @Transactional
    public void seatsReleased(GdsTasks.Task task) {
        Order order = lockFor(task);
        gdsTasks.remove(task.id());
        // Seats are also released after a change or a failure, when the order has nothing more to do.
        if (task.gdsReference().equals(order.currentGdsReference()) && allowed(order, OrderEvent.SEATS_RELEASED)) {
            long refund = FareBrand.refundOnCancellation(order.itinerary);
            if (refund > 0) {
                refund(order, refund);
            }
            move(order, OrderEvent.SEATS_RELEASED, refund > 0 ? "Cancelled and refunded" : "Cancelled, no refund due");
        }
    }

    // --- helpers ---

    private Order move(Order order, OrderEvent event, String detail) {
        OrderState from = order.state;
        order.state = OrderStateMachine.next(from, event)
                .orElseThrow(() -> new IllegalStateException(event + " is not allowed in " + from));
        repository.update(order);
        repository.addHistory(order.id, order.state, detail);
        count(order.state);
        log.info("Order {} {} -> {} ({})", order.reference, from, order.state, event);
        return order;
    }

    private void refund(Order order, long amountMinor) {
        order.paidMinor -= amountMinor;
        requestPayment(order, UUID.randomUUID(), Payments.Kind.REFUND, amountMinor);
    }

    private void requestPayment(Order order, UUID paymentId, Payments.Kind kind, long amountMinor) {
        // Keyed by order, so the payment service sees an order's charges before its refunds.
        outbox.send(Payments.REQUESTED, order.reference, new Payments.Requested(paymentId, order.reference, kind,
                amountMinor, order.itinerary.currency(), order.paymentToken));
    }

    private void count(OrderState state) {
        metrics.counter("orders.transitions", "to", state.name()).increment();
    }

    private Order lock(String reference) {
        return repository.lock(reference).orElseThrow(() -> Problem.of(HttpStatus.NOT_FOUND, "Order not found"));
    }

    private Order lockFor(GdsTasks.Task task) {
        return lock(task.gdsReference().substring(0, task.gdsReference().indexOf('-')));
    }

    private static boolean isCurrentAttempt(Order order, GdsTasks.Task task) {
        return task.gdsReference().equals(order.attemptedGdsReference());
    }

    private static boolean allowed(Order order, OrderEvent event) {
        return OrderStateMachine.next(order.state, event).isPresent();
    }

    private static void requireAllowed(Order order, OrderEvent event) {
        if (!allowed(order, event)) {
            throw Problem.of(HttpStatus.CONFLICT, "This cannot be done while the order is " + order.state);
        }
    }

    private static void requireNotDeparted(Order order) {
        if (order.itinerary.departure().isBefore(Instant.now())) {
            throw Problem.of(HttpStatus.CONFLICT, "The flight has already departed");
        }
    }

    private static String newReference() {
        StringBuilder reference = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            reference.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return reference.toString();
    }
}
