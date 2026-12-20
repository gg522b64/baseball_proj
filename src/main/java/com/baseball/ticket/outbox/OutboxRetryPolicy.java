package com.baseball.ticket.outbox;

import java.time.Duration;
import java.time.Instant;

/**
 * 발행 실패 후 다음 시도 시각. 지수 백오프이며 상한을 둔다.
 */
public final class OutboxRetryPolicy {

    private OutboxRetryPolicy() {
    }

    public static Instant nextAttemptAt(Instant now, int attemptCountAfterFailure, Duration baseDelay, Duration maxDelay) {
        int shift = Math.max(0, attemptCountAfterFailure - 1);
        long multiplier = 1L << Math.min(shift, 16);
        Duration delay = baseDelay.multipliedBy(multiplier);
        if (delay.compareTo(maxDelay) > 0) {
            delay = maxDelay;
        }
        return now.plus(delay);
    }
}
