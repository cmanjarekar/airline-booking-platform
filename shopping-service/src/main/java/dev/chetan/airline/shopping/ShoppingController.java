package dev.chetan.airline.shopping;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

@RestController
@RequestMapping("/v1/offers")
class ShoppingController {

    private static final Logger log = LoggerFactory.getLogger(ShoppingController.class);
    private static final int MAX_DAYS_AHEAD = 330;

    private final OfferService offers;

    ShoppingController(OfferService offers) {
        this.offers = offers;
    }

    @Operation(summary = "Search for flights (NDC AirShopping)", description =
            "Airports: LHR, EDI, MAD, JFK, DXB, BOM, SIN, CPT. source says whether the GDS answered (LIVE), the cache "
                    + "did (CACHE), or an older cache entry was used because the GDS is down (STALE).")
    @GetMapping
    OfferService.Search search(@RequestParam @Pattern(regexp = "[A-Z]{3}") String origin,
                               @RequestParam @Pattern(regexp = "[A-Z]{3}") String destination,
                               @RequestParam LocalDate date,
                               @RequestParam(defaultValue = "1") @Min(1) @Max(9) int passengers) {
        LocalDate today = LocalDate.now();
        if (date.isBefore(today) || date.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "date must be between today and " + MAX_DAYS_AHEAD + " days ahead");
        }
        if (origin.equals(destination)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "origin and destination must be different");
        }
        return offers.search(origin, destination, date, passengers);
    }

    @Operation(summary = "Look up one offer (NDC OfferPrice)")
    @GetMapping("/{offerId}")
    Offer offer(@PathVariable String offerId) {
        return offers.find(offerId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "This offer does not exist or has expired. Search again."));
    }

    @ExceptionHandler(HttpClientErrorException.NotFound.class)
    ProblemDetail unknownAirport() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Unknown airport");
    }

    @ExceptionHandler(GdsUnavailableException.class)
    ResponseEntity<ProblemDetail> gdsUnavailable(GdsUnavailableException e) {
        log.warn("{}: {}", e.getMessage(), e.getCause().toString());
        return unavailable(e.getMessage());
    }

    /** Offers have to be stored to be booked later, so they do need Redis. */
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> offersUnavailable(DataAccessException e) {
        log.warn("Offer store failed: {}", e.toString());
        return unavailable("Offers cannot be stored or read at the moment");
    }

    private static ResponseEntity<ProblemDetail> unavailable(String detail) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "10")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, detail));
    }
}
