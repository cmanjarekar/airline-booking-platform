package dev.chetan.airline.perf;

import io.gatling.javaapi.core.Simulation;

import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.feed;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.pause;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;

/** Customers who search, think, book, and wait for their ticket. Settings: -Drate=20 -Dseconds=60 */
public class BookingSimulation extends Simulation {

    {
        int rate = Airline.setting("rate", 20);
        int seconds = Airline.setting("seconds", 60);
        setUp(scenario("Book").exec(feed(Airline.trips()), Airline.SEARCH,
                        pause(Duration.ofSeconds(1), Duration.ofSeconds(3)),
                        Airline.bookAndWait(Duration.ofSeconds(30)))
                .injectOpen(rampUsersPerSec(1).to(rate).during(10), constantUsersPerSec(rate).during(seconds)))
                .protocols(Airline.PROTOCOL)
                .assertions(global().failedRequests().percent().lt(0.1),
                        details("create order").responseTime().percentile(95.0).lt(500));
    }
}
