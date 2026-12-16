package dev.chetan.airline.perf;

import io.gatling.javaapi.core.Simulation;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.feed;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;

/** A steady rate of flight searches. Settings: -Drate=500 -Dseconds=60 */
public class SearchSimulation extends Simulation {

    {
        int rate = Airline.setting("rate", 500);
        int seconds = Airline.setting("seconds", 60);
        setUp(scenario("Search").exec(feed(Airline.trips()), Airline.SEARCH)
                .injectOpen(rampUsersPerSec(1).to(rate).during(10), constantUsersPerSec(rate).during(seconds)))
                .protocols(Airline.PROTOCOL)
                .assertions(details("search").failedRequests().percent().lt(0.1),
                        details("search").responseTime().percentile(95.0).lt(300));
    }
}
