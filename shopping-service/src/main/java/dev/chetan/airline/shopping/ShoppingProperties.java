package dev.chetan.airline.shopping;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("shopping")
record ShoppingProperties(String gdsUrl, Duration offerLifetime, Cache cache) {

    record Cache(boolean enabled, Duration freshFor, Duration usableFor) {
    }
}
