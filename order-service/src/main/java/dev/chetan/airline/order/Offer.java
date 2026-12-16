package dev.chetan.airline.order;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** The shopping service's offer, kept with the order because it is what the customer agreed to buy. */
record Offer(String offerId, String flightNumber, String origin, String destination, Instant departure,
             Instant arrival, String cabin, FareBrand fareBrand, int passengers, long totalMinor, String currency,
             Instant expiresAt) {

    LocalDate date() {
        return LocalDate.ofInstant(departure, ZoneOffset.UTC);
    }

    String describe() {
        return flightNumber + " " + origin + "-" + destination + " on " + date();
    }
}
