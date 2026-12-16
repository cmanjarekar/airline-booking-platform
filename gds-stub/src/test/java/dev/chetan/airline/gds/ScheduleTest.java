package dev.chetan.airline.gds;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduleTest {

    private static final LocalDate DATE = LocalDate.of(2027, 3, 1);
    private final Schedule schedule = new Schedule();

    @Test
    void aFlightCanBeFoundAgainFromItsNumber() {
        assertThat(schedule.flights("LHR", "JFK", DATE)).hasSize(4)
                .allSatisfy(f -> assertThat(schedule.flight(f.flightNumber(), DATE)).isEqualTo(f));
        assertThat(schedule.flights("CPT", "SIN", DATE)).allSatisfy(f ->
                assertThat(schedule.flight(f.flightNumber(), DATE)).isEqualTo(f));
    }

    @Test
    void unknownAirportsAndFlightsAreErrors() {
        assertThatThrownBy(() -> schedule.flights("LHR", "XXX", DATE)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> schedule.flight("YY100", DATE)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> schedule.flight("YY999", DATE)).isInstanceOf(NoSuchElementException.class);
    }
}
