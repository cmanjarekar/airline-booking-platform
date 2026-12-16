package dev.chetan.airline.shopping;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.core.registry.EntryAddedEvent;
import io.github.resilience4j.core.registry.EntryRemovedEvent;
import io.github.resilience4j.core.registry.EntryReplacedEvent;
import io.github.resilience4j.core.registry.RegistryEventConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Logs why a breaker opened. Without this only "the breaker is open" is seen, not the failures that opened it. */
@Component
class BreakerLogging implements RegistryEventConsumer<CircuitBreaker> {

    private static final Logger log = LoggerFactory.getLogger(BreakerLogging.class);

    @Override
    public void onEntryAddedEvent(EntryAddedEvent<CircuitBreaker> added) {
        CircuitBreaker breaker = added.getAddedEntry();
        breaker.getEventPublisher()
                .onError(e -> log.info("Breaker {}: call failed after {} ms: {}", breaker.getName(),
                        e.getElapsedDuration().toMillis(), e.getThrowable().toString()))
                .onStateTransition(e -> log.warn("Breaker {}: {} ({}% failed, {}% slow)", breaker.getName(),
                        e.getStateTransition(), breaker.getMetrics().getFailureRate(),
                        breaker.getMetrics().getSlowCallRate()));
    }

    @Override
    public void onEntryRemovedEvent(EntryRemovedEvent<CircuitBreaker> removed) {
    }

    @Override
    public void onEntryReplacedEvent(EntryReplacedEvent<CircuitBreaker> replaced) {
    }
}
