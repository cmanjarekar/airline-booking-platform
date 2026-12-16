package dev.chetan.airline.gds;

import dev.chetan.airline.gds.Reservations.Booking;
import dev.chetan.airline.gds.Reservations.Cabin;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/gds")
class GdsController {

    record CabinAvailability(Cabin cabin, int seatsLeft, long fareMinor) {
    }

    record FlightAvailability(String flightNumber, String origin, String destination, Instant departure,
                              Instant arrival, List<CabinAvailability> cabins) {
    }

    record BookingRequest(@NotBlank String reference, @NotBlank String flightNumber, @NotNull LocalDate date,
                          @NotNull Cabin cabin, @NotNull @Size(min = 1, max = 9) List<@NotBlank String> passengers) {
    }

    record BookingResponse(String pnr) {
    }

    record TicketResponse(List<String> ticketNumbers) {
    }

    private final Schedule schedule;
    private final Reservations reservations;
    private final Faults faults;

    GdsController(Schedule schedule, Reservations reservations, Faults faults) {
        this.schedule = schedule;
        this.reservations = reservations;
        this.faults = faults;
    }

    @GetMapping("/availability")
    List<FlightAvailability> availability(@RequestParam String origin, @RequestParam String destination,
                                          @RequestParam LocalDate date) {
        faults.apply();
        return schedule.flights(origin, destination, date).stream()
                .map(f -> new FlightAvailability(f.flightNumber(), f.origin(), f.destination(), f.departure(),
                        f.arrival(), List.of(
                        new CabinAvailability(Cabin.ECONOMY,
                                reservations.seatsLeft(f.flightNumber(), date, Cabin.ECONOMY), f.economyFareMinor()),
                        new CabinAvailability(Cabin.BUSINESS,
                                reservations.seatsLeft(f.flightNumber(), date, Cabin.BUSINESS), f.businessFareMinor()))))
                .toList();
    }

    @PostMapping("/bookings")
    BookingResponse book(@Valid @RequestBody BookingRequest r) {
        faults.apply();
        schedule.flight(r.flightNumber(), r.date()); // must exist
        Booking booking = reservations.book(r.reference(), r.flightNumber(), r.date(), r.cabin(), r.passengers());
        return new BookingResponse(booking.pnr());
    }

    @PostMapping("/bookings/{reference}/tickets")
    TicketResponse ticket(@PathVariable String reference) {
        faults.apply();
        return new TicketResponse(reservations.ticket(reference).ticketNumbers());
    }

    @DeleteMapping("/bookings/{reference}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@PathVariable String reference) {
        faults.apply();
        reservations.release(reference);
    }

    @GetMapping("/admin/faults")
    Faults.Settings faults() {
        return faults.get();
    }

    @PutMapping("/admin/faults")
    Faults.Settings setFaults(@RequestBody Faults.Settings settings) {
        faults.set(settings);
        return settings;
    }

    @ExceptionHandler(Reservations.SoldOutException.class)
    ProblemDetail soldOut(Reservations.SoldOutException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }
}
