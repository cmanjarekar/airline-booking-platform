package dev.chetan.airline.order;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class ShoppingClient {

    private final RestClient http;

    ShoppingClient(RestClient.Builder builder, OrderProperties properties) {
        this.http = builder.baseUrl(properties.shoppingUrl()).build();
    }

    @CircuitBreaker(name = "shopping")
    public Offer offer(String offerId) {
        return http.get().uri("/v1/offers/{id}", offerId).retrieve().body(Offer.class);
    }
}
