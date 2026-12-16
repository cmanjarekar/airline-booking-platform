package dev.chetan.airline.shopping;

import java.time.Instant;
import java.util.List;

/** What the GDS said about one route on one day, and when it said it. */
record Availability(Instant fetchedAt, List<Flight> flights) {

    record Flight(String flightNumber, String origin, String destination, Instant departure, Instant arrival,
                  List<CabinAvailability> cabins) {
    }

    record CabinAvailability(Cabin cabin, int seatsLeft, long fareMinor) {
    }

    enum Cabin {
        ECONOMY, BUSINESS
    }
}
