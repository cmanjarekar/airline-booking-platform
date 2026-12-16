package dev.chetan.airline.gds;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/** Makes the stub slow or unreliable on request, so the callers' defences can be tested and demonstrated. */
@Component
class Faults {

    /** errorPercent: how many requests in 100 fail with a 503. latencyMs: the average time each request takes. */
    record Settings(int errorPercent, long latencyMs) {
    }

    private volatile Settings settings;

    Faults(@Value("${gds.latency}") Duration latency) {
        settings = new Settings(0, latency.toMillis());
    }

    Settings get() {
        return settings;
    }

    void set(Settings settings) {
        this.settings = settings;
    }

    void apply() {
        Settings s = settings;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (s.latencyMs() > 0) {
            try {
                Thread.sleep(random.nextLong(s.latencyMs() / 2, s.latencyMs() * 3 / 2 + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (random.nextInt(100) < s.errorPercent()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Simulated outage");
        }
    }
}
