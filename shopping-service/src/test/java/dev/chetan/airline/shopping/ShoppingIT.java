package dev.chetan.airline.shopping;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

// The long timeout keeps a slow first call from being retried, which would spoil the counts of GDS calls.
@SpringBootTest(properties = {"max-concurrent-requests=60", "spring.http.client.read-timeout=10s"})
@AutoConfigureMockMvc
class ShoppingIT {

    private static final String AVAILABILITY = "/gds/availability";
    private static final LocalDate DATE = LocalDate.now().plusDays(30);
    private static final WireMockServer GDS = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        GDS.start();
    }

    @TestConfiguration
    static class Containers {

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        }
    }

    @DynamicPropertySource
    static void gds(DynamicPropertyRegistry registry) {
        registry.add("shopping.gds-url", GDS::baseUrl);
    }

    @AfterAll
    static void stop() {
        GDS.stop();
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    CircuitBreakerRegistry breakers;

    @BeforeEach
    void reset() {
        GDS.resetAll();
        redis.execute((org.springframework.data.redis.core.RedisCallback<Void>) c -> {
            c.serverCommands().flushAll();
            return null;
        });
        breakers.circuitBreaker("gds").reset();
        gdsWorks(0);
    }

    @Test
    void offersCanBeLookedUpAgain() throws Exception {
        JsonNode result = search(2);
        assertThat(result.get("source").asText()).isEqualTo("LIVE");
        JsonNode offers = result.get("offers");
        assertThat(offers).as("business has only one seat left").hasSize(2);
        assertThat(offers.get(0).get("totalMinor").asLong()).isEqualTo(20_000);
        assertThat(offers.get(1).get("totalMinor").asLong()).as("flex costs 40% more").isEqualTo(28_000);

        MockHttpServletResponse found = call("/v1/offers/" + offers.get(1).get("offerId").asText());
        assertThat(json.readTree(found.getContentAsString())).isEqualTo(offers.get(1));
        assertThat(call("/v1/offers/nothing-0").getStatus()).isEqualTo(404);
    }

    @Test
    void aFreshAnswerIsReused() throws Exception {
        search(1);
        assertThat(search(1).get("source").asText()).isEqualTo("CACHE");
        assertThat(gdsCalls()).isEqualTo(1);
    }

    @Test
    void fiftySearchesAtOnceAskTheGdsOnce() throws Exception {
        gdsWorks(400);
        Callable<JsonNode> search = () -> search(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<JsonNode> f : pool.invokeAll(Collections.nCopies(50, search))) {
                assertThat(f.get().get("offers")).isNotEmpty();
            }
        }
        assertThat(gdsCalls()).isEqualTo(1);
    }

    @Test
    void requestsBeyondTheLimitAreRefusedAtOnce() throws Exception {
        gdsWorks(800);
        Callable<Integer> search = () -> call(searchUrl(1)).getStatus();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(Collections.nCopies(100, search))) {
                statuses.add(f.get());
            }
            assertThat(Collections.frequency(statuses, 503)).isEqualTo(40);
            assertThat(Collections.frequency(statuses, 200)).isEqualTo(60);
        }
        assertThat(call(searchUrl(1)).getStatus()).as("the slots are free again").isEqualTo(200);
    }

    @Test
    void anOldAnswerIsUsedWhenTheGdsIsDown() throws Exception {
        search(1);
        gdsFails();
        makeCacheEntriesOld();
        assertThat(search(1).get("source").asText()).isEqualTo("STALE");
    }

    @Test
    void theBreakerStopsCallingAGdsThatIsDownAndRecovers() throws Exception {
        gdsFails();
        for (int i = 0; i < 10; i++) {
            MockHttpServletResponse response = call(searchUrl(1));
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getHeader("Retry-After")).isNotNull();
        }
        CircuitBreaker breaker = breakers.circuitBreaker("gds");
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhenOpened = gdsCalls();
        for (int i = 0; i < 20; i++) {
            call(searchUrl(1));
        }
        assertThat(gdsCalls()).as("no calls while open").isEqualTo(callsWhenOpened);

        gdsWorks(0);
        breaker.transitionToHalfOpenState();
        for (int i = 1; i <= 3; i++) {
            call("/v1/offers?origin=LHR&destination=JFK&date=" + DATE.plusDays(i));
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void badQuestionsDoNotCountAsOutages() throws Exception {
        GDS.stubFor(get(urlPathEqualTo(AVAILABILITY)).willReturn(aResponse().withStatus(404)));
        for (int i = 0; i < 15; i++) {
            assertThat(call(searchUrl(1)).getStatus()).isEqualTo(400);
        }
        assertThat(breakers.circuitBreaker("gds").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(call(searchUrl(10)).getStatus()).as("too many passengers").isEqualTo(400);
        assertThat(call("/v1/offers?origin=LHR&destination=LHR&date=" + DATE).getStatus()).isEqualTo(400);
        assertThat(call("/v1/offers?origin=LHR&destination=JFK&date=2020-01-01").getStatus()).isEqualTo(400);
    }

    private void makeCacheEntriesOld() throws Exception {
        for (String key : redis.keys("availability:*")) {
            ObjectNode entry = (ObjectNode) json.readTree(redis.opsForValue().get(key));
            entry.put("fetchedAt", Instant.now().minusSeconds(120).toString());
            redis.opsForValue().set(key, entry.toString());
        }
    }

    private static void gdsWorks(int delayMs) {
        GDS.stubFor(get(urlPathEqualTo(AVAILABILITY)).willReturn(okJson("""
                [{"flightNumber":"YY112","origin":"LHR","destination":"JFK",
                  "departure":"%1$sT07:00:00Z","arrival":"%1$sT14:00:00Z",
                  "cabins":[{"cabin":"ECONOMY","seatsLeft":9,"fareMinor":10000},
                            {"cabin":"BUSINESS","seatsLeft":1,"fareMinor":35000}]}]""".formatted(DATE))
                .withFixedDelay(delayMs)));
    }

    private static void gdsFails() {
        GDS.stubFor(get(urlPathEqualTo(AVAILABILITY)).willReturn(aResponse().withStatus(503)));
    }

    private static int gdsCalls() {
        return GDS.countRequestsMatching(getRequestedFor(urlPathEqualTo(AVAILABILITY)).build()).getCount();
    }

    private static String searchUrl(int passengers) {
        return "/v1/offers?origin=LHR&destination=JFK&date=" + DATE + "&passengers=" + passengers;
    }

    private JsonNode search(int passengers) throws Exception {
        MockHttpServletResponse response = call(searchUrl(passengers));
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse call(String url) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url))
                .andReturn().getResponse();
    }
}
