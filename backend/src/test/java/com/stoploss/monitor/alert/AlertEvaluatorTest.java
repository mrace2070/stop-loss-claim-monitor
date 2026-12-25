package com.stoploss.monitor.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class AlertEvaluatorTest {

    private static final long DED = 100_000_00L; // $100,000

    @Test
    void noneCrossed() {
        assertThat(AlertEvaluator.thresholdsToFire(49_999_99L, DED, Set.of())).isEmpty();
    }

    @Test
    void fiftyCrossed() {
        assertThat(AlertEvaluator.thresholdsToFire(50_000_00L, DED, Set.of()))
                .containsExactly(50);
    }

    @Test
    void fiftyAndSeventyFiveCrossedInOnePass() {
        assertThat(AlertEvaluator.thresholdsToFire(80_000_00L, DED, Set.of()))
                .containsExactly(50, 75);
    }

    @Test
    void allThreeFireWhenSpendExceedsDeductible() {
        assertThat(AlertEvaluator.thresholdsToFire(110_000_00L, DED, Set.of()))
                .containsExactly(50, 75, 100);
    }

    @Test
    void alreadyFiredSuppressesButLowerStillFires() {
        // 100 already fired (e.g. prior upload); upload drops spend below 100 but still above 75.
        // 50 and 75 may have missed firing earlier if the first upload jumped straight to 100 at
        // an odd ordering; this guards the generic case.
        assertThat(AlertEvaluator.thresholdsToFire(80_000_00L, DED, Set.of(100)))
                .containsExactly(50, 75);
    }

    @Test
    void allAlreadyFiredNothingNew() {
        assertThat(AlertEvaluator.thresholdsToFire(999_999_99L, DED, Set.of(50, 75, 100))).isEmpty();
    }

    @Test
    void zeroDeductibleFiresNothing() {
        assertThat(AlertEvaluator.thresholdsToFire(1L, 0L, Set.of())).isEmpty();
    }
}
