package dev.chetan.airline.perf;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.asLongAsDuring;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.pause;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/** The steps the simulations are built from. */
final class Airline {

    private static final String SHOPPING = System.getProperty("shopping", "http://localhost:8081");
    private static final String ORDERS = System.getProperty("orders", "http://localhost:8082");
    private static final String GDS = System.getProperty("gds", "http://localhost:8090");
    private static final List<String> AIRPORTS = List.of("LHR", "EDI", "MAD", "JFK", "DXB", "BOM", "SIN", "CPT");

    /** Connections are shared between users, as they would be behind a load balancer. */
    static final HttpProtocolBuilder PROTOCOL = http.acceptHeader("application/json").shareConnections();

    private Airline() {
    }

    static int setting(String name, int defaultValue) {
        return Integer.getInteger(name, defaultValue);
    }

    /** Any route, up to 60 days ahead. Near dates are searched more than far ones, as in real life. */
    static Iterator<Map<String, Object>> trips() {
        return Stream.generate(() -> {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            int from = random.nextInt(AIRPORTS.size());
            int to = (from + random.nextInt(1, AIRPORTS.size())) % AIRPORTS.size();
            double u = random.nextDouble();
            LocalDate date = LocalDate.now().plusDays(1 + (int) (60 * u * u));
            return Map.<String, Object>of("origin", AIRPORTS.get(from), "destination", AIRPORTS.get(to),
                    "date", date.toString(), "key", UUID.randomUUID().toString());
        }).iterator();
    }

    static final ChainBuilder SEARCH = exec(http("search")
            .get(SHOPPING + "/v1/offers?origin=#{origin}&destination=#{destination}&date=#{date}")
            .check(status().is(200), jsonPath("$.offers[*].offerId").findRandom().saveAs("offerId")));

    /** Books the offer and follows the order until it is ticketed, like a booking page would. */
    static ChainBuilder bookAndWait(Duration patience) {
        return exec(http("create order").post(ORDERS + "/v1/orders")
                .header("Idempotency-Key", "#{key}")
                .header("Content-Type", "application/json")
                .body(StringBody("""
                        {"offerId":"#{offerId}","passengers":[{"givenName":"Load","surname":"Test"}],
                         "paymentToken":"tok_visa"}"""))
                .check(status().is(202), jsonPath("$.reference").saveAs("reference"),
                        jsonPath("$.state").saveAs("state")))
                .exitHereIfFailed()
                .exec(asLongAsDuring(s -> !"CONFIRMED".equals(s.getString("state")), patience).on(
                        pause(Duration.ofMillis(500)),
                        exec(http("get order").get(ORDERS + "/v1/orders/#{reference}")
                                .check(status().is(200), jsonPath("$.state").saveAs("state")))))
                .exec(http("order is ticketed").get(ORDERS + "/v1/orders/#{reference}")
                        .check(status().is(200), jsonPath("$.state").is("CONFIRMED")));
    }

    static ChainBuilder setGdsFaults(String name, int errorPercent) {
        return exec(http(name).put(GDS + "/gds/admin/faults")
                .header("Content-Type", "application/json")
                .body(StringBody("{\"errorPercent\":" + errorPercent + ",\"latencyMs\":80}"))
                .check(status().is(200)));
    }
}
