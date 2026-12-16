package dev.chetan.airline.shopping;

import java.time.Instant;

/** A price the airline promises to honour until it expires. */
public record Offer(String offerId, String flightNumber, String origin, String destination, Instant departure,
                    Instant arrival, Availability.Cabin cabin, FareBrand fareBrand, int passengers, long totalMinor,
                    String currency, Instant expiresAt) {
}
