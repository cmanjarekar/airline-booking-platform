package dev.chetan.airline.shopping;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.Semaphore;

/**
 * Refuses requests beyond a fixed number at once. With virtual threads nothing else does: a service that falls behind
 * would accept thousands of requests, run out of memory and finish none of them. A quick 503 for a few keeps the rest
 * fast. Found with the load tests, see the README.
 */
@Component
class ConcurrencyLimit extends OncePerRequestFilter {

    private final Semaphore slots;
    private final Counter rejected;

    ConcurrencyLimit(@Value("${max-concurrent-requests}") int limit, MeterRegistry metrics) {
        this.slots = new Semaphore(limit);
        this.rejected = metrics.counter("requests.rejected");
    }

    /** Health checks and metrics must work when the service is busy. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!slots.tryAcquire()) {
            rejected.increment();
            response.setHeader(HttpHeaders.RETRY_AFTER, "1");
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            slots.release();
        }
    }
}
