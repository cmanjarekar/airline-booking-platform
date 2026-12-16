package dev.chetan.airline.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Whole orders through the HTTP API, with real PostgreSQL and Kafka. The GDS and shopping service are WireMock. */
@SpringBootTest
@AutoConfigureMockMvc
class OrderFlowIT {

    private static final LocalDate DATE = LocalDate.now().plusDays(40);
    private static final String SOLD_OUT_FLIGHT = "YY199";
    private static final WireMockServer HTTP = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private static final List<JsonNode> PAYMENT_REQUESTS = new CopyOnWriteArrayList<>();

    static {
        HTTP.start();
    }

    @TestConfiguration
    static class Infrastructure {

        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgres() {
            return new PostgreSQLContainer<>("postgres:17-alpine");
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafka() {
            return new KafkaContainer("apache/kafka:3.9.1");
        }
    }

    /** Answers every payment twice, as Kafka sometimes does, so every test also proves repeats are harmless. */
    @TestConfiguration
    static class PaymentServiceStub {

        @Autowired
        KafkaTemplate<String, String> kafka;
        @Autowired
        ObjectMapper json;

        @KafkaListener(topics = Payments.REQUESTED, groupId = "payment-stub")
        void pay(String message) throws Exception {
            JsonNode node = json.readTree(message);
            PAYMENT_REQUESTS.add(node);
            Payments.Requested r = json.treeToValue(node, Payments.Requested.class);
            Payments.Outcome outcome = r.kind() == Payments.Kind.REFUND ? Payments.Outcome.REFUNDED
                    : r.paymentToken().equals("tok_declined") || r.amountMinor() == 666
                    ? Payments.Outcome.DECLINED : Payments.Outcome.AUTHORISED;
            String reply = json.writeValueAsString(new Payments.Completed(r.paymentId(), r.orderReference(),
                    r.kind(), r.amountMinor(), outcome));
            kafka.send(Payments.COMPLETED, r.orderReference(), reply);
            kafka.send(Payments.COMPLETED, r.orderReference(), reply);
        }
    }

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry registry) {
        registry.add("orders.gds-url", HTTP::baseUrl);
        registry.add("orders.shopping-url", HTTP::baseUrl);
    }

    @AfterAll
    static void stop() {
        HTTP.stop();
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    CircuitBreakerRegistry breakers;

    @BeforeEach
    void reset() {
        HTTP.resetAll();
        breakers.getAllCircuitBreakers().forEach(b -> b.reset());
        offer("light", "YY112", "ECONOMY_LIGHT", 20_000);
        offer("flex", "YY113", "ECONOMY_FLEX", 28_000);
        offer("cheap-flex", "YY114", "ECONOMY_FLEX", 21_000);
        offer("soldout", SOLD_OUT_FLIGHT, "ECONOMY_FLEX", 30_000);
        offer("declined-change", "YY115", "ECONOMY_FLEX", 28_666);
        HTTP.stubFor(get(urlPathMatching("/v1/offers/expired")).willReturn(aResponse().withStatus(404)));
        HTTP.stubFor(post(urlEqualTo("/gds/bookings")).willReturn(okJson("{\"pnr\":\"PNR123\"}")));
        HTTP.stubFor(post(urlEqualTo("/gds/bookings"))
                .withRequestBody(matchingJsonPath("$[?(@.flightNumber == '" + SOLD_OUT_FLIGHT + "')]"))
                .willReturn(aResponse().withStatus(409)));
        HTTP.stubFor(post(urlPathMatching("/gds/bookings/.*/tickets"))
                .willReturn(okJson("{\"ticketNumbers\":[\"999-1234567890\"]}")));
        HTTP.stubFor(delete(urlPathMatching("/gds/bookings/.*")).willReturn(aResponse().withStatus(204)));
    }

    @Test
    void anOrderIsPaidAndTicketed() throws Exception {
        JsonNode order = book("flex");
        assertThat(order.get("state").asText()).isEqualTo("CONFIRMED");
        assertThat(order.get("paidMinor").asLong()).isEqualTo(28_000);
        assertThat(order.get("pnr").asText()).isEqualTo("PNR123");
        assertThat(order.get("ticketNumbers")).hasSize(1);
        assertThat(order.get("history")).as("repeated messages add nothing").hasSize(3);
    }

    @Test
    void aDeclinedPaymentNeverReachesTheGds() throws Exception {
        String reference = create("flex", "tok_declined", key()).get("reference").asText();
        JsonNode order = awaitState(reference, "FAILED");
        assertThat(order.get("message").asText()).contains("declined");
        assertThat(order.get("paidMinor").asLong()).isZero();
        assertThat(HTTP.getAllServeEvents()).noneMatch(e -> e.getRequest().getUrl().startsWith("/gds"));
    }

    @Test
    void aSoldOutFlightIsRefunded() throws Exception {
        String reference = create("soldout", "tok_visa", key()).get("reference").asText();
        JsonNode order = awaitState(reference, "FAILED");
        assertThat(order.get("paidMinor").asLong()).isZero();
        assertRefunded(reference, 30_000);
    }

    @Test
    void anOrderWaitsForAGdsThatIsDown() throws Exception {
        HTTP.stubFor(post(urlEqualTo("/gds/bookings")).inScenario("outage").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("second"));
        HTTP.stubFor(post(urlEqualTo("/gds/bookings")).inScenario("outage").whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(500)).willSetStateTo("recovered"));
        HTTP.stubFor(post(urlEqualTo("/gds/bookings")).inScenario("outage").whenScenarioStateIs("recovered")
                .willReturn(okJson("{\"pnr\":\"LATER1\"}")));
        assertThat(book("flex").get("pnr").asText()).isEqualTo("LATER1");
    }

    @Test
    void changingToADearerFlightChargesTheDifferenceAndReleasesTheOldSeat() throws Exception {
        String reference = book("light").get("reference").asText();
        change(reference, "flex", 202);
        JsonNode order = awaitFlight(reference, "YY113");
        assertThat(order.get("paidMinor").asLong()).as("new fare plus a £60 fee").isEqualTo(28_000 + 6_000);
        awaitReleased(reference + "-1");
        assertThat(releases(reference + "-2")).isZero();
    }

    @Test
    void changingToACheaperFlightRefundsTheDifference() throws Exception {
        String reference = book("flex").get("reference").asText();
        change(reference, "cheap-flex", 202);
        assertThat(awaitFlight(reference, "YY114").get("paidMinor").asLong()).isEqualTo(21_000);
        assertRefunded(reference, 7_000);
    }

    @Test
    void aChangeThatFailsLeavesTheOriginalFlight() throws Exception {
        String reference = book("flex").get("reference").asText();
        change(reference, "soldout", 202);
        JsonNode order = await().atMost(Duration.ofSeconds(30))
                .until(() -> order(reference), o -> o.get("history").size() == 6);
        assertThat(order.get("state").asText()).isEqualTo("CONFIRMED");
        assertThat(order.at("/flight/flightNumber").asText()).isEqualTo("YY113");
        assertThat(order.get("paidMinor").asLong()).isEqualTo(28_000);
        assertRefunded(reference, 2_000);
        awaitReleased(reference + "-2");
        assertThat(releases(reference + "-1")).as("the original booking is untouched").isZero();

        change(reference, "declined-change", 202);
        JsonNode declined = await().atMost(Duration.ofSeconds(30))
                .until(() -> order(reference), o -> o.get("history").size() == 8);
        assertThat(declined.at("/flight/flightNumber").asText()).isEqualTo("YY113");
        assertThat(declined.get("message").asText()).contains("declined");
    }

    @Test
    void cancellingFollowsTheFareRules() throws Exception {
        String flex = book("flex").get("reference").asText();
        assertThat(read(call(MockMvcRequestBuilders.get("/v1/orders/" + flex + "/cancellation-quote")))
                .get("refundMinor").asLong()).isEqualTo(28_000);
        assertThat(cancel(flex).getStatus()).isEqualTo(202);
        assertThat(awaitState(flex, "CANCELLED").get("paidMinor").asLong()).isZero();
        assertRefunded(flex, 28_000);
        assertThat(cancel(flex).getStatus()).as("twice").isEqualTo(409);
        assertThat(change(flex, "light", 409).get("detail").asText()).contains("CANCELLED");

        String light = book("light").get("reference").asText();
        cancel(light);
        assertThat(awaitState(light, "CANCELLED").get("paidMinor").asLong()).isEqualTo(20_000);
    }

    @Test
    void twentyIdenticalRequestsAtOnceMakeOneOrder() throws Exception {
        String key = key();
        Callable<JsonNode> request = () -> create("flex", "tok_visa", key);
        Set<String> references = new HashSet<>();
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (Future<JsonNode> f : pool.invokeAll(Collections.nCopies(20, request))) {
                references.add(f.get().get("reference").asText());
            }
        }
        assertThat(references).hasSize(1);
        String reference = references.iterator().next();
        awaitState(reference, "CONFIRMED");
        assertThat(PAYMENT_REQUESTS.stream().filter(p -> p.get("orderReference").asText().equals(reference))).hasSize(1);

        assertThat(call(createRequest("light", "tok_visa", key)).getStatus()).as("same key, other offer").isEqualTo(422);
    }

    @Test
    void badRequestsAreExplained() throws Exception {
        MockHttpServletResponse expired = call(createRequest("expired", "tok_visa", key()));
        assertThat(expired.getStatus()).isEqualTo(422);
        assertThat(expired.getContentAsString()).contains("Search again");
        assertThat(call(MockMvcRequestBuilders.get("/v1/orders/NOSUCH")).getStatus()).isEqualTo(404);
        assertThat(call(MockMvcRequestBuilders.post("/v1/orders").header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).getStatus()).isEqualTo(400);
    }

    // --- helpers ---

    private static void offer(String id, String flight, String brand, long total) {
        HTTP.stubFor(get(urlEqualTo("/v1/offers/" + id)).willReturn(okJson("""
                {"offerId":"%s","flightNumber":"%s","origin":"LHR","destination":"JFK",
                 "departure":"%sT07:00:00Z","arrival":"%sT14:00:00Z","cabin":"ECONOMY","fareBrand":"%s",
                 "passengers":1,"totalMinor":%d,"currency":"GBP","expiresAt":"2099-01-01T00:00:00Z"}"""
                .formatted(id, flight, DATE, DATE, brand, total))));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static MockHttpServletRequestBuilder createRequest(String offerId, String token, String key) {
        return MockMvcRequestBuilders.post("/v1/orders").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"offerId":"%s","passengers":[{"givenName":"Ada","surname":"Example"}],"paymentToken":"%s"}"""
                        .formatted(offerId, token));
    }

    private JsonNode create(String offerId, String token, String key) throws Exception {
        MockHttpServletResponse response = call(createRequest(offerId, token, key));
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(202);
        return read(response);
    }

    private JsonNode book(String offerId) throws Exception {
        return awaitState(create(offerId, "tok_visa", key()).get("reference").asText(), "CONFIRMED");
    }

    private JsonNode change(String reference, String offerId, int expectedStatus) throws Exception {
        MockHttpServletResponse response = call(MockMvcRequestBuilders.post("/v1/orders/" + reference + "/changes")
                .contentType(MediaType.APPLICATION_JSON).content("{\"offerId\":\"" + offerId + "\"}"));
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expectedStatus);
        return read(response);
    }

    private MockHttpServletResponse cancel(String reference) throws Exception {
        return call(MockMvcRequestBuilders.post("/v1/orders/" + reference + "/cancellation"));
    }

    private JsonNode order(String reference) throws Exception {
        return read(call(MockMvcRequestBuilders.get("/v1/orders/" + reference)));
    }

    private JsonNode awaitState(String reference, String state) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> order(reference), o -> o.get("state").asText().equals(state));
    }

    private JsonNode awaitFlight(String reference, String flight) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> order(reference), o -> o.at("/flight/flightNumber").asText().equals(flight));
    }

    private void assertRefunded(String reference, long amount) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(PAYMENT_REQUESTS)
                .filteredOn(p -> p.get("orderReference").asText().equals(reference)
                        && p.get("kind").asText().equals("REFUND"))
                .extracting(p -> p.get("amountMinor").asLong()).containsExactly(amount));
    }

    private void awaitReleased(String gdsReference) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(releases(gdsReference)).isEqualTo(1));
    }

    private static int releases(String gdsReference) {
        return HTTP.countRequestsMatching(
                deleteRequestedFor(urlEqualTo("/gds/bookings/" + gdsReference)).build()).getCount();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode read(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }
}
