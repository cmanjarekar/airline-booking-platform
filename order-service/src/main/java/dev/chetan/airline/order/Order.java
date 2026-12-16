package dev.chetan.airline.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One row of the orders table. Only {@link OrderService} changes it, and only while holding the row lock. */
final class Order {

    UUID id;
    String reference;
    String idempotencyKey;
    String requestHash;
    OrderState state;
    Offer itinerary;
    List<Passenger> passengers;
    String paymentToken;
    long paidMinor;
    String pnr;
    List<String> ticketNumbers = List.of();
    String message;
    int bookingNumber = 1;
    int latestAttempt = 1;
    Offer pendingItinerary;
    UUID pendingPaymentId;
    long pendingAmountMinor;
    Instant createdAt;

    /** The GDS booking the customer is flying on. */
    String currentGdsReference() {
        return reference + "-" + bookingNumber;
    }

    /** The GDS booking being attempted. The same as the current one unless a change is in progress. */
    String attemptedGdsReference() {
        return reference + "-" + latestAttempt;
    }

    Offer itineraryToBook() {
        return pendingItinerary != null ? pendingItinerary : itinerary;
    }

    void clearPending() {
        pendingItinerary = null;
        pendingPaymentId = null;
        pendingAmountMinor = 0;
    }
}
