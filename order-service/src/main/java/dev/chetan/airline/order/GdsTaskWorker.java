package dev.chetan.airline.order;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Makes the calls to the GDS, outside any database transaction, and reports the result to {@link OrderService}.
 * If the GDS is down, orders wait here and continue when it comes back.
 */
@Component
class GdsTaskWorker {

    private static final Logger log = LoggerFactory.getLogger(GdsTaskWorker.class);
    private static final Duration LEASE = Duration.ofSeconds(30);

    private final GdsTasks tasks;
    private final GdsClient gds;
    private final OrderRepository repository;
    private final OrderService orders;
    private final Traces traces;
    private final Duration bookingDeadline;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    GdsTaskWorker(GdsTasks tasks, GdsClient gds, OrderRepository repository, OrderService orders, Traces traces,
                  OrderProperties properties) {
        this.tasks = tasks;
        this.gds = gds;
        this.repository = repository;
        this.orders = orders;
        this.traces = traces;
        this.bookingDeadline = properties.bookingDeadline();
        this.slots = new Semaphore(properties.gdsConcurrency());
    }

    @Scheduled(fixedDelayString = "${orders.poll-interval}")
    void poll() {
        int free = slots.availablePermits(); // only this method takes permits, so they are still free below
        if (free == 0) {
            return;
        }
        for (GdsTasks.Task task : tasks.claim(free, LEASE)) {
            slots.acquireUninterruptibly();
            executor.submit(() -> {
                try {
                    traces.continueFrom(task.traceparent(), "gds " + task.kind().name().toLowerCase(), () -> run(task));
                } catch (RuntimeException e) {
                    log.error("Task {} failed unexpectedly and will be tried again", task, e);
                } finally {
                    slots.release();
                }
            });
        }
    }

    private void run(GdsTasks.Task task) {
        try {
            switch (task.kind()) {
                case BOOK -> book(task);
                case RELEASE -> {
                    gds.release(task.gdsReference());
                    orders.seatsReleased(task);
                }
            }
        } catch (CallNotPermittedException e) {
            retryOrGiveUp(task, Duration.ofSeconds(3), e);
        } catch (HttpClientErrorException e) {
            if (task.kind() == GdsTasks.Kind.BOOK) {
                orders.ticketingFailed(task, "The flight is no longer available");
            } else {
                retryOrGiveUp(task, backoff(task.attempts()), e);
            }
        } catch (org.springframework.web.client.RestClientException e) {
            retryOrGiveUp(task, backoff(task.attempts()), e);
        }
    }

    private void book(GdsTasks.Task task) {
        Order order = repository.find(task.orderId()).orElseThrow();
        GdsClient.Ticketed result =
                gds.bookAndTicket(task.gdsReference(), order.itineraryToBook(), order.passengers);
        orders.ticketsIssued(task, result.pnr(), result.ticketNumbers());
    }

    /** Booking stops making sense after a while. Giving seats back never does, or they would stay blocked. */
    private void retryOrGiveUp(GdsTasks.Task task, Duration delay, RuntimeException cause) {
        boolean tooLate = task.createdAt().plus(bookingDeadline).isBefore(Instant.now());
        if (task.kind() == GdsTasks.Kind.BOOK && tooLate) {
            orders.ticketingFailed(task, "The reservation system did not respond in time");
            return;
        }
        log.warn("GDS {} {} attempt {} failed, next in {}: {}", task.kind(), task.gdsReference(), task.attempts(),
                delay, cause.toString());
        tasks.retryIn(task.id(), delay);
    }

    /** 1s, 2s, 4s... up to 30s, with some randomness so a recovering GDS is not hit by everyone at once. */
    private static Duration backoff(int attempts) {
        long base = Math.min(30_000, 1000L << Math.min(attempts - 1, 5));
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(base / 2, base + 1));
    }
}
