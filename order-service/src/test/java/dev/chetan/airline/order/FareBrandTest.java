package dev.chetan.airline.order;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FareBrandTest {

    @Test
    void flexFaresAreRefundedAndLightFaresAreNot() {
        assertThat(FareBrand.refundOnCancellation(offer(FareBrand.ECONOMY_FLEX, 28_000))).isEqualTo(28_000);
        assertThat(FareBrand.refundOnCancellation(offer(FareBrand.ECONOMY_LIGHT, 20_000))).isZero();
    }

    @Test
    void lightFaresPayTheFeeForEachPassengerAndNeverGetCashBack() {
        Offer light = offer(FareBrand.ECONOMY_LIGHT, 20_000); // two passengers
        assertThat(FareBrand.costOfChange(light, offer(FareBrand.ECONOMY_LIGHT, 25_000))).isEqualTo(5_000 + 12_000);
        assertThat(FareBrand.costOfChange(light, offer(FareBrand.ECONOMY_LIGHT, 10_000))).isEqualTo(12_000);
    }

    @Test
    void flexFaresPayOrGetBackExactlyTheDifference() {
        Offer flex = offer(FareBrand.ECONOMY_FLEX, 28_000);
        assertThat(FareBrand.costOfChange(flex, offer(FareBrand.ECONOMY_FLEX, 30_000))).isEqualTo(2_000);
        assertThat(FareBrand.costOfChange(flex, offer(FareBrand.ECONOMY_FLEX, 21_000))).isEqualTo(-7_000);
    }

    private static Offer offer(FareBrand brand, long total) {
        return new Offer("x-0", "YY112", "LHR", "JFK", Instant.now(), Instant.now(), "ECONOMY", brand, 2, total,
                "GBP", Instant.now());
    }
}
