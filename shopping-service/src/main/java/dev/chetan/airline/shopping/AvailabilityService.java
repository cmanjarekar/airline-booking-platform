package dev.chetan.airline.shopping;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Availability through a cache with two ages. While an entry is fresh it answers on its own. After that the GDS is
 * asked again, but the old entry is kept a while longer in case the GDS cannot answer.
 */
@Service
class AvailabilityService {

    enum Source {
        LIVE, CACHE, STALE
    }

    record Result(Availability availability, Source source) {
    }

    private static final Logger log = LoggerFactory.getLogger(AvailabilityService.class);

    private final GdsClient gds;
    private final JsonCache cache;
    private final ShoppingProperties.Cache settings;
    private final MeterRegistry metrics;
    private final Map<String, CompletableFuture<Availability>> inProgress = new ConcurrentHashMap<>();

    AvailabilityService(GdsClient gds, JsonCache cache, ShoppingProperties properties, MeterRegistry metrics) {
        this.gds = gds;
        this.cache = cache;
        this.settings = properties.cache();
        this.metrics = metrics;
    }

    Result find(String origin, String destination, LocalDate date) {
        Result result = settings.enabled()
                ? findCached(origin, destination, date)
                : new Result(ask(origin, destination, date), Source.LIVE);
        metrics.counter("shopping.availability", "source", result.source().name()).increment();
        return result;
    }

    private Result findCached(String origin, String destination, LocalDate date) {
        String key = "availability:" + origin + ":" + destination + ":" + date;
        Optional<Availability> cached = readCache(key);
        if (cached.filter(this::isFresh).isPresent()) {
            return new Result(cached.get(), Source.CACHE);
        }
        try {
            return new Result(askOnce(key, origin, destination, date), Source.LIVE);
        } catch (HttpClientErrorException e) {
            throw e; // a wrong question, not an outage
        } catch (RuntimeException e) {
            if (cached.isPresent()) {
                log.warn("GDS unavailable, using availability from {}: {}", cached.get().fetchedAt(), e.toString());
                return new Result(cached.get(), Source.STALE);
            }
            throw new GdsUnavailableException(e);
        }
    }

    /** When a popular entry expires, many searches miss together. One asks the GDS and the others share its answer. */
    private Availability askOnce(String key, String origin, String destination, LocalDate date) {
        CompletableFuture<Availability> mine = new CompletableFuture<>();
        CompletableFuture<Availability> existing = inProgress.putIfAbsent(key, mine);
        if (existing != null) {
            try {
                return existing.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException cause ? cause : e;
            }
        }
        try {
            // Someone may have finished between this search reading the cache and getting here.
            Optional<Availability> justWritten = readCache(key).filter(this::isFresh);
            Availability answer = justWritten.orElseGet(() -> ask(origin, destination, date));
            mine.complete(answer);
            if (justWritten.isEmpty()) {
                writeCache(key, answer);
            }
            return answer;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inProgress.remove(key);
        }
    }

    private boolean isFresh(Availability a) {
        return a.fetchedAt().plus(settings.freshFor()).isAfter(Instant.now());
    }

    /** Without Redis searches are slower but still work, as long as the GDS does. */
    private Optional<Availability> readCache(String key) {
        try {
            return cache.get(key, Availability.class);
        } catch (DataAccessException e) {
            log.warn("Cache read failed: {}", e.toString());
            return Optional.empty();
        }
    }

    private void writeCache(String key, Availability answer) {
        try {
            cache.put(key, answer, settings.usableFor());
        } catch (DataAccessException e) {
            log.warn("Cache write failed: {}", e.toString());
        }
    }

    private Availability ask(String origin, String destination, LocalDate date) {
        return new Availability(Instant.now(), gds.availability(origin, destination, date));
    }
}
