package dev.chetan.airline.gds;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * An invented timetable: four flights a day between every pair of airports. Nothing is stored, because a flight number
 * and a date are enough to work out the rest. "YY" is the code IATA reserves for "any airline".
 */
@Component
class Schedule {

    record Airport(String code, double latitude, double longitude) {
    }

    record Flight(String flightNumber, LocalDate date, String origin, String destination,
                  Instant departure, Instant arrival, long economyFareMinor, long businessFareMinor) {
    }

    private static final List<Airport> AIRPORTS = List.of(
            new Airport("LHR", 51.47, -0.45), new Airport("EDI", 55.95, -3.37), new Airport("MAD", 40.47, -3.56),
            new Airport("JFK", 40.64, -73.78), new Airport("DXB", 25.25, 55.36), new Airport("BOM", 19.09, 72.87),
            new Airport("SIN", 1.36, 103.99), new Airport("CPT", -33.97, 18.60));
    private static final List<LocalTime> DEPARTURES =
            List.of(LocalTime.of(7, 0), LocalTime.of(11, 30), LocalTime.of(16, 0), LocalTime.of(20, 45));
    private static final int FIRST_NUMBER = 100;

    private final Map<String, Integer> indexByCode = AIRPORTS.stream()
            .collect(java.util.stream.Collectors.toMap(Airport::code, AIRPORTS::indexOf));

    List<Flight> flights(String origin, String destination, LocalDate date) {
        int from = index(origin);
        int to = index(destination);
        List<Flight> flights = new ArrayList<>();
        if (from != to) {
            for (int slot = 0; slot < DEPARTURES.size(); slot++) {
                flights.add(flight(from, to, slot, date));
            }
        }
        return flights;
    }

    Flight flight(String flightNumber, LocalDate date) {
        if (!flightNumber.matches("YY\\d{3}")) {
            throw new NoSuchElementException("No such flight " + flightNumber);
        }
        int n = Integer.parseInt(flightNumber.substring(2)) - FIRST_NUMBER;
        int slots = DEPARTURES.size();
        int from = n / slots / AIRPORTS.size();
        int to = n / slots % AIRPORTS.size();
        if (n < 0 || from >= AIRPORTS.size() || from == to) {
            throw new NoSuchElementException("No such flight " + flightNumber);
        }
        return flight(from, to, n % slots, date);
    }

    private Flight flight(int from, int to, int slot, LocalDate date) {
        Airport origin = AIRPORTS.get(from);
        Airport destination = AIRPORTS.get(to);
        double km = distanceKm(origin, destination);
        Instant departure = date.atTime(DEPARTURES.get(slot)).toInstant(ZoneOffset.UTC);
        Duration duration = Duration.ofMinutes(30 + Math.round(km / 850 * 60));
        // Popular departure times cost more.
        long economy = Math.round(40 + km * 0.07) * (slot == 1 || slot == 2 ? 115 : 100);
        String number = "YY" + (FIRST_NUMBER + (from * AIRPORTS.size() + to) * DEPARTURES.size() + slot);
        return new Flight(number, date, origin.code(), destination.code(), departure, departure.plus(duration),
                economy, economy * 7 / 2);
    }

    private int index(String code) {
        Integer index = indexByCode.get(code);
        if (index == null) {
            throw new NoSuchElementException("Unknown airport " + code);
        }
        return index;
    }

    private static double distanceKm(Airport a, Airport b) {
        double dLat = Math.toRadians(b.latitude() - a.latitude());
        double dLon = Math.toRadians(b.longitude() - a.longitude());
        double h = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(Math.toRadians(a.latitude()))
                * Math.cos(Math.toRadians(b.latitude())) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * 6371 * Math.asin(Math.sqrt(h));
    }
}
