package dev.chetan.airline.order;

enum OrderState {
    /** Waiting for the payment service. */
    AWAITING_PAYMENT,
    /** Paid. Seats are being booked and tickets issued at the GDS. */
    TICKETING,
    CONFIRMED,
    /** A change costs more, and the difference is being charged. The original booking is untouched. */
    CHANGE_AWAITING_PAYMENT,
    /** The new flight is being booked. The original booking is released only once that has worked. */
    CHANGE_TICKETING,
    /** The customer cancelled, and the seats are being given back. */
    CANCELLING,
    CANCELLED,
    /** Never confirmed: payment was declined or the seats were gone. Anything paid is refunded. */
    FAILED
}
