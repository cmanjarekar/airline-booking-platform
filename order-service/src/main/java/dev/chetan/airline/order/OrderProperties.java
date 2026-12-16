package dev.chetan.airline.order;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("orders")
record OrderProperties(String gdsUrl, String shoppingUrl, Duration pollInterval, int gdsConcurrency,
                       Duration bookingDeadline) {
}
