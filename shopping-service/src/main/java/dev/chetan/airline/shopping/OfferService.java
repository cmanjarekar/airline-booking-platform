package dev.chetan.airline.shopping;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
class OfferService {

    record Search(AvailabilityService.Source source, List<Offer> offers) {
    }

    private record OfferSet(List<Offer> offers) {
    }

    private final AvailabilityService availability;
    private final JsonCache cache;
    private final ShoppingProperties properties;

    OfferService(AvailabilityService availability, JsonCache cache, ShoppingProperties properties) {
        this.availability = availability;
        this.cache = cache;
        this.properties = properties;
    }

    /** All offers of a search are stored under one key, so a search costs one Redis write however many it returns. */
    Search search(String origin, String destination, LocalDate date, int passengers) {
        AvailabilityService.Result result = availability.find(origin, destination, date);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(properties.offerLifetime());
        String setId = UUID.randomUUID().toString().replace("-", "");
        List<Offer> offers = new ArrayList<>();
        for (Availability.Flight flight : result.availability().flights()) {
            if (flight.departure().isBefore(now)) {
                continue;
            }
            for (FareBrand brand : FareBrand.values()) {
                flight.cabins().stream()
                        .filter(c -> c.cabin() == brand.cabin && c.seatsLeft() >= passengers)
                        .findFirst()
                        .ifPresent(c -> offers.add(new Offer(setId + "-" + offers.size(), flight.flightNumber(),
                                flight.origin(), flight.destination(), flight.departure(), flight.arrival(),
                                brand.cabin, brand, passengers, brand.price(c.fareMinor(), passengers), "GBP",
                                expiresAt)));
            }
        }
        if (!offers.isEmpty()) {
            cache.put("offers:" + setId, new OfferSet(offers), properties.offerLifetime());
        }
        return new Search(result.source(), offers);
    }

    Optional<Offer> find(String offerId) {
        String setId = offerId.replaceFirst("-.*", "");
        return cache.get("offers:" + setId, OfferSet.class).stream()
                .flatMap(set -> set.offers().stream())
                .filter(o -> o.offerId().equals(offerId)).findFirst();
    }
}
