package dev.chetan.airline.order;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;

/**
 * Bookings at the GDS. There is no retry here: {@link GdsTaskWorker} retries with the same reference, which the GDS
 * treats as the same booking, so repeating a call that did work is harmless.
 */
@Component
class GdsClient {

    record Ticketed(String pnr, List<String> ticketNumbers) {
    }

    private record BookingRequest(String reference, String flightNumber, LocalDate date, String cabin,
                                  List<String> passengers) {
    }

    private record BookingResponse(String pnr) {
    }

    private record TicketResponse(List<String> ticketNumbers) {
    }

    private final RestClient http;

    GdsClient(RestClient.Builder builder, OrderProperties properties) {
        this.http = builder.baseUrl(properties.gdsUrl()).build();
    }

    @CircuitBreaker(name = "gds")
    public Ticketed bookAndTicket(String reference, Offer offer, List<Passenger> passengers) {
        BookingResponse booking = http.post().uri("/gds/bookings")
                .body(new BookingRequest(reference, offer.flightNumber(), offer.date(), offer.cabin(),
                        passengers.stream().map(Passenger::fullName).toList()))
                .retrieve().body(BookingResponse.class);
        TicketResponse tickets = http.post().uri("/gds/bookings/{ref}/tickets", reference)
                .retrieve().body(TicketResponse.class);
        return new Ticketed(booking.pnr(), tickets.ticketNumbers());
    }

    @CircuitBreaker(name = "gds")
    public void release(String reference) {
        http.delete().uri("/gds/bookings/{ref}", reference).retrieve().toBodilessEntity();
    }
}
