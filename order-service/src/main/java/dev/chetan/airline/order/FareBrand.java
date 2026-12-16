package dev.chetan.airline.order;

/** What each fare allows after it has been booked. */
enum FareBrand {
    ECONOMY_LIGHT(false, 60_00),
    ECONOMY_FLEX(true, 0),
    BUSINESS_FLEX(true, 0);

    private final boolean refundable;
    private final long changeFeePerPassengerMinor;

    FareBrand(boolean refundable, long changeFeePerPassengerMinor) {
        this.refundable = refundable;
        this.changeFeePerPassengerMinor = changeFeePerPassengerMinor;
    }

    static long refundOnCancellation(Offer current) {
        return current.fareBrand().refundable ? current.totalMinor() : 0;
    }

    /** Above zero: the customer pays this much. Below zero: they get it back. */
    static long costOfChange(Offer current, Offer wanted) {
        long fee = current.fareBrand().changeFeePerPassengerMinor * current.passengers();
        long difference = wanted.totalMinor() - current.totalMinor();
        if (difference < 0 && !current.fareBrand().refundable) {
            difference = 0; // a cheaper flight does not turn a non-refundable fare into cash
        }
        return difference + fee;
    }
}
