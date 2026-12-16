package dev.chetan.airline.gds;

import dev.chetan.airline.gds.Reservations.Cabin;
import dev.chetan.airline.gds.Reservations.SoldOutException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationsTest {

    private static final LocalDate DATE = LocalDate.of(2027, 3, 1);
    private static final List<String> ONE = List.of("Ada Example");

    private final Reservations reservations = new Reservations();

    @Test
    void neverSellsMoreSeatsThanThereAre() {
        AtomicInteger sold = new AtomicInteger();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                String reference = "R" + i;
                pool.submit(() -> {
                    reservations.book(reference, "YY104", DATE, Cabin.BUSINESS, ONE);
                    sold.incrementAndGet();
                });
            }
        }
        assertThat(sold).hasValue(24);
        assertThat(reservations.seatsLeft("YY104", DATE, Cabin.BUSINESS)).isZero();
    }

    @Test
    void repeatingARequestChangesNothing() {
        var first = reservations.book("A", "YY104", DATE, Cabin.ECONOMY, ONE);
        assertThat(reservations.book("A", "YY104", DATE, Cabin.ECONOMY, ONE)).isEqualTo(first);
        assertThat(reservations.ticket("A")).isEqualTo(reservations.ticket("A"));
        assertThat(reservations.seatsLeft("YY104", DATE, Cabin.ECONOMY)).isEqualTo(149);

        reservations.release("A");
        reservations.release("A");
        assertThat(reservations.seatsLeft("YY104", DATE, Cabin.ECONOMY)).isEqualTo(150);
    }

    @Test
    void aBookingThatArrivesAfterItsCancellationIsRefused() {
        reservations.release("LATE");
        assertThatThrownBy(() -> reservations.book("LATE", "YY104", DATE, Cabin.ECONOMY, ONE))
                .isInstanceOf(SoldOutException.class);
        assertThat(reservations.seatsLeft("YY104", DATE, Cabin.ECONOMY)).isEqualTo(150);
    }
}
