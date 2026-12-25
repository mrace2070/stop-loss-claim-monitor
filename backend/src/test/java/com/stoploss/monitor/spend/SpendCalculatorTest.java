package com.stoploss.monitor.spend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SpendCalculatorTest {

    @Test
    void zeroSpend() {
        var r = SpendCalculator.compute(0L, 100_000_00L);
        assertThat(r.spendCents()).isZero();
        assertThat(r.pctUsed()).isZero();
        assertThat(r.excessCents()).isZero();
    }

    @Test
    void underDeductible() {
        var r = SpendCalculator.compute(30_000_00L, 100_000_00L);
        assertThat(r.pctUsed()).isEqualTo(30);
        assertThat(r.excessCents()).isZero();
    }

    @Test
    void overDeductible() {
        var r = SpendCalculator.compute(150_000_00L, 100_000_00L);
        assertThat(r.pctUsed()).isEqualTo(150);
        assertThat(r.excessCents()).isEqualTo(50_000_00L);
    }

    @Test
    void floorsPctUsed() {
        // 49.9% of a $100 deductible → pct = 49, not 50
        var r = SpendCalculator.compute(49_90L, 100_00L);
        assertThat(r.pctUsed()).isEqualTo(49);
    }

    @Test
    void rejectsNonPositiveDeductible() {
        assertThatThrownBy(() -> SpendCalculator.compute(1L, 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
