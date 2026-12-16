package dev.chetan.airline.shopping;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;

/**
 * The only place that talks to the GDS. One quick retry covers a blip. The circuit breaker stops calling a GDS that is
 * down, so searches fail fast instead of piling up, and the bulkhead caps how many can wait on it at once.
 */
@Component
class GdsClient {

    private final RestClient http;

    GdsClient(RestClient.Builder builder, ShoppingProperties properties) {
        this.http = builder.baseUrl(properties.gdsUrl()).build();
    }

    @Retry(name = "gds")
    @CircuitBreaker(name = "gds")
    @Bulkhead(name = "gds")
    public List<Availability.Flight> availability(String origin, String destination, LocalDate date) {
        return http.get()
                .uri("/gds/availability?origin={o}&destination={d}&date={date}", origin, destination, date)
                .retrieve().body(new ParameterizedTypeReference<>() {
                });
    }
}
