package dev.chetan.airline.order;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OrderStateMachineTest {

    @Test
    void finishedOrdersNeverMove() {
        for (OrderEvent event : OrderEvent.values()) {
            assertThat(OrderStateMachine.next(OrderState.CANCELLED, event)).isEmpty();
            assertThat(OrderStateMachine.next(OrderState.FAILED, event)).isEmpty();
        }
    }

    @Test
    void everyOtherStateHasAWayOut() {
        EnumSet.complementOf(EnumSet.of(OrderState.CANCELLED, OrderState.FAILED)).forEach(state ->
                assertThat(Arrays.stream(OrderEvent.values()).anyMatch(e -> OrderStateMachine.next(state, e).isPresent()))
                        .as(state.name()).isTrue());
    }

    @Test
    void aFailedChangeKeepsTheOriginalFlight() {
        for (OrderState state : Set.of(OrderState.CHANGE_AWAITING_PAYMENT, OrderState.CHANGE_TICKETING)) {
            OrderEvent failure = state == OrderState.CHANGE_TICKETING
                    ? OrderEvent.TICKETING_FAILED : OrderEvent.PAYMENT_DECLINED;
            assertThat(OrderStateMachine.next(state, failure)).isEqualTo(Optional.of(OrderState.CONFIRMED));
        }
    }

    @Test
    void anOrderCanBeCancelledOnlyWhenNothingIsInProgress() {
        for (OrderState state : OrderState.values()) {
            assertThat(OrderStateMachine.next(state, OrderEvent.CANCEL_REQUESTED).isPresent())
                    .as(state.name()).isEqualTo(state == OrderState.CONFIRMED);
        }
    }
}
