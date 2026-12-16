package dev.chetan.airline.perf;

import io.gatling.javaapi.core.Simulation;

import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.feed;
import static io.gatling.javaapi.core.CoreDsl.nothingFor;
import static io.gatling.javaapi.core.CoreDsl.scenario;

/**
 * Searches and bookings carry on while the GDS fails every request from the second to the third minute.
 * Every order accepted during the outage must still be ticketed. Settings: -DsearchRate=300 -DbookingRate=5
 */
public class GdsOutageSimulation extends Simulation {

    {
        Duration total = Duration.ofMinutes(4);
        setUp(
                scenario("Search").exec(feed(Airline.trips()), Airline.SEARCH)
                        .injectOpen(constantUsersPerSec(Airline.setting("searchRate", 300)).during(total)),
                scenario("Book").exec(feed(Airline.trips()), Airline.SEARCH.exitHereIfFailed(),
                                Airline.bookAndWait(Duration.ofSeconds(120)))
                        .injectOpen(constantUsersPerSec(Airline.setting("bookingRate", 5)).during(total)),
                scenario("Outage").exec(Airline.setGdsFaults("GDS goes down", 100))
                        .pause(Duration.ofSeconds(60))
                        .exec(Airline.setGdsFaults("GDS comes back", 0))
                        .injectOpen(nothingFor(Duration.ofSeconds(60)), atOnceUsers(1)))
                .protocols(Airline.PROTOCOL)
                .assertions(details("order is ticketed").failedRequests().count().is(0L),
                        details("search").responseTime().percentile(95.0).lt(500));
    }
}
