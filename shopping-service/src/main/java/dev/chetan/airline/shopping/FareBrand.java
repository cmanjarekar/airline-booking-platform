package dev.chetan.airline.shopping;

import dev.chetan.airline.shopping.Availability.Cabin;

/** The products sold in each cabin. What each one allows after booking is decided by the order service. */
enum FareBrand {
    ECONOMY_LIGHT(Cabin.ECONOMY, 100),
    ECONOMY_FLEX(Cabin.ECONOMY, 140),
    BUSINESS_FLEX(Cabin.BUSINESS, 100);

    final Cabin cabin;
    private final int percentOfFare;

    FareBrand(Cabin cabin, int percentOfFare) {
        this.cabin = cabin;
        this.percentOfFare = percentOfFare;
    }

    long price(long fareMinor, int passengers) {
        return fareMinor * percentOfFare / 100 * passengers;
    }
}
