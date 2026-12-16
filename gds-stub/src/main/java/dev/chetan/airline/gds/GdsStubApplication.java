package dev.chetan.airline.gds;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Pretends to be a third party's global distribution system (GDS): schedules, seat inventory, bookings and tickets.
 * It can also be told to misbehave, which is what makes it useful.
 */
@SpringBootApplication
public class GdsStubApplication {

    public static void main(String[] args) {
        SpringApplication.run(GdsStubApplication.class, args);
    }
}
