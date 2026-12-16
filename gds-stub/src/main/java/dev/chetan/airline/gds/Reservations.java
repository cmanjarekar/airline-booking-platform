package dev.chetan.airline.gds;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

/**
 * Seats and bookings, held in memory. Every operation is keyed by the caller's own reference and can be repeated
 * safely, which is what lets callers retry after a timeout without knowing whether the first attempt worked.
 */
@Component
class Reservations {

    enum Cabin {
        ECONOMY(150), BUSINESS(24);

        final int seats;

        Cabin(int seats) {
            this.seats = seats;
        }
    }

    static class SoldOutException extends RuntimeException {
        SoldOutException(String message) {
            super(message);
        }
    }

    record Booking(String pnr, String seatKey, List<String> passengers, List<String> ticketNumbers, boolean released) {
    }

    private static final String PNR_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final Map<String, Booking> bookings = new ConcurrentHashMap<>();
    private final Map<String, Integer> seatsTaken = new ConcurrentHashMap<>();

    int seatsLeft(String flightNumber, LocalDate date, Cabin cabin) {
        return cabin.seats - seatsTaken.getOrDefault(seatKey(flightNumber, date, cabin), 0);
    }

    Booking book(String reference, String flightNumber, LocalDate date, Cabin cabin, List<String> passengers) {
        // compute() runs at most once at a time per key, so one reference can never take seats twice
        return bookings.compute(reference, (ref, existing) -> {
            if (existing != null) {
                if (existing.released()) {
                    throw new SoldOutException("Booking " + ref + " was already released");
                }
                return existing;
            }
            String key = seatKey(flightNumber, date, cabin);
            seatsTaken.merge(key, passengers.size(), (taken, wanted) -> {
                if (taken + wanted > cabin.seats) {
                    throw new SoldOutException("Not enough " + cabin + " seats left on " + flightNumber);
                }
                return taken + wanted;
            });
            return new Booking(newPnr(), key, List.copyOf(passengers), List.of(), false);
        });
    }

    Booking ticket(String reference) {
        Booking booking = bookings.computeIfPresent(reference, (ref, b) -> {
            if (b.released() || !b.ticketNumbers().isEmpty()) {
                return b;
            }
            List<String> tickets = IntStream.range(0, b.passengers().size())
                    .mapToObj(i -> "999-" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L)).toList();
            return new Booking(b.pnr(), b.seatKey(), b.passengers(), tickets, false);
        });
        if (booking == null || booking.released()) {
            throw new NoSuchElementException("No such booking " + reference);
        }
        return booking;
    }

    /**
     * Gives the seats back. An unknown reference is remembered as released, so a booking request that was delayed on the
     * network and arrives after its cancellation is refused instead of taking seats nobody will use.
     */
    void release(String reference) {
        bookings.compute(reference, (ref, b) -> {
            if (b != null && !b.released()) {
                seatsTaken.computeIfPresent(b.seatKey(), (k, taken) -> taken - b.passengers().size());
            }
            return new Booking(b == null ? null : b.pnr(), null, List.of(), List.of(), true);
        });
    }

    private static String seatKey(String flightNumber, LocalDate date, Cabin cabin) {
        return flightNumber + "/" + date + "/" + cabin;
    }

    private static String newPnr() {
        StringBuilder pnr = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            pnr.append(PNR_ALPHABET.charAt(ThreadLocalRandom.current().nextInt(PNR_ALPHABET.length())));
        }
        return pnr.toString();
    }
}
