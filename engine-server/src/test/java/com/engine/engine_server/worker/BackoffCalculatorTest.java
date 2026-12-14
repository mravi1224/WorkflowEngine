package com.engine.engine_server.worker;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BackoffCalculatorTest {
    @Test
    void exponentialBackoffAndJitterStayWithinBounds() {
        assertDelayRange(1, 5000, 7000);
        assertDelayRange(2, 10000, 12000);
        assertDelayRange(3, 20000, 22000);
        assertDelayRange(10, 300000, 302000);
        assertDelayRange(50, 300000, 302000);
    }

    @Test
    void rejectsInvalidAttempt() {
        assertThatThrownBy(() -> BackoffCalculator.delayMillis(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BackoffCalculator.delayMillis(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertDelayRange(int attempt, long minimum, long maximum) {
        for (int i = 0; i < 100; i++) {
            assertThat(BackoffCalculator.delayMillis(attempt))
                    .isBetween(minimum, maximum);
        }
    }
}
