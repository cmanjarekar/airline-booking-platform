package dev.chetan.airline.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Requests are accepted straight away (202) and finish in the background. Clients follow progress with GET.
 */
@RestController
@RequestMapping("/v1/orders")
class OrderController {

    record CreateOrder(@NotBlank String offerId, @NotNull @Size(min = 1, max = 9) List<@Valid Passenger> passengers,
                       @NotBlank @Size(max = 100) String paymentToken) {
    }

    record ChangeOrder(@NotBlank String offerId) {
    }

    record Flight(String flightNumber, String origin, String destination, Instant departure, Instant arrival,
                  FareBrand fareBrand, long totalMinor, String currency) {

        static Flight of(Offer o) {
            return new Flight(o.flightNumber(), o.origin(), o.destination(), o.departure(), o.arrival(),
                    o.fareBrand(), o.totalMinor(), o.currency());
        }
    }

    record OrderView(String reference, OrderState state, String message, Flight flight, List<Passenger> passengers,
                     long paidMinor, String pnr, List<String> ticketNumbers,
                     List<OrderRepository.HistoryEntry> history) {
    }

    record CancellationQuote(long refundMinor, String currency) {
    }

    private final OrderService orders;
    private final OrderRepository repository;
    private final ShoppingClient shopping;
    private final ObjectMapper json;

    OrderController(OrderService orders, OrderRepository repository, ShoppingClient shopping, ObjectMapper json) {
        this.orders = orders;
        this.repository = repository;
        this.shopping = shopping;
        this.json = json;
    }

    @Operation(summary = "Book an offer (NDC OrderCreate)", description =
            "Send the same Idempotency-Key again to repeat a request safely. Use paymentToken tok_declined to see a "
                    + "declined payment; any other value is accepted.")
    @PostMapping
    ResponseEntity<OrderView> create(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
                                     @Valid @RequestBody CreateOrder request) {
        String hash = hash(request);
        Optional<Order> existing = repository.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return accepted(sameRequest(existing.get(), hash));
        }
        Offer offer = offer(request.offerId());
        if (offer.passengers() != request.passengers().size()) {
            throw Problem.of(HttpStatus.UNPROCESSABLE_ENTITY, "The offer is for " + offer.passengers() + " passengers");
        }
        Order order = orders.create(key, hash, offer, request.passengers(), request.paymentToken())
                .orElseGet(() -> sameRequest(repository.findByIdempotencyKey(key).orElseThrow(), hash));
        return accepted(order);
    }

    @Operation(summary = "Retrieve an order (NDC OrderRetrieve)")
    @GetMapping("/{reference}")
    OrderView get(@PathVariable String reference) {
        return view(find(reference));
    }

    @Operation(summary = "Move an order to a new offer (NDC OrderChange)", description =
            "The original flight is kept until the new one is ticketed.")
    @PostMapping("/{reference}/changes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderView change(@PathVariable String reference, @Valid @RequestBody ChangeOrder request) {
        find(reference);
        return view(orders.change(reference, offer(request.offerId())));
    }

    @Operation(summary = "See what cancelling would refund")
    @GetMapping("/{reference}/cancellation-quote")
    CancellationQuote quote(@PathVariable String reference) {
        Offer itinerary = find(reference).itinerary;
        return new CancellationQuote(FareBrand.refundOnCancellation(itinerary), itinerary.currency());
    }

    @Operation(summary = "Cancel an order (NDC OrderCancel)")
    @PostMapping("/{reference}/cancellation")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderView cancel(@PathVariable String reference) {
        return view(orders.cancel(reference));
    }

    /** The price always comes from the shopping service, never from the client. */
    private Offer offer(String offerId) {
        try {
            return shopping.offer(offerId);
        } catch (HttpClientErrorException e) {
            throw Problem.of(HttpStatus.UNPROCESSABLE_ENTITY, "The offer does not exist or has expired. Search again.");
        } catch (RestClientException | CallNotPermittedException e) {
            throw Problem.of(HttpStatus.SERVICE_UNAVAILABLE, "Offers cannot be checked at the moment");
        }
    }

    private Order find(String reference) {
        return repository.find(reference).orElseThrow(() -> Problem.of(HttpStatus.NOT_FOUND, "Order not found"));
    }

    private static Order sameRequest(Order order, String hash) {
        if (!order.requestHash.equals(hash)) {
            throw Problem.of(HttpStatus.UNPROCESSABLE_ENTITY,
                    "This Idempotency-Key was already used for a different request");
        }
        return order;
    }

    private ResponseEntity<OrderView> accepted(Order order) {
        return ResponseEntity.accepted().location(URI.create("/v1/orders/" + order.reference)).body(view(order));
    }

    private OrderView view(Order o) {
        return new OrderView(o.reference, o.state, o.message, Flight.of(o.itinerary), o.passengers, o.paidMinor,
                o.pnr, o.ticketNumbers, repository.history(o.id));
    }

    private String hash(CreateOrder request) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
