package com.engine.engine_server.worker;

import java.util.concurrent.ThreadLocalRandom;

final class BackoffCalculator {
    static long delayMillis(int attempt) {
        if (attempt <= 0) {
            throw new IllegalArgumentException("attempt must be >= 1");
        }

        int exponent = Math.min(attempt - 1, 10);
        long baseSeconds = Math.min(5L * (1L << exponent), 300L);
        long jitterMillis = ThreadLocalRandom.current().nextLong(0, 2001);
        return baseSeconds * 1000L + jitterMillis;
    }
}
