package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class OutboxRetryPolicyTest {

    @Test
    void doublesDelayUntilConfiguredCap() {
        Instant now = Instant.parse("2026-12-20T12:00:00Z");
        Duration base = Duration.ofSeconds(1);
        Duration max = Duration.ofSeconds(60);

        assertThat(OutboxRetryPolicy.nextAttemptAt(now, 1, base, max)).isEqualTo(now.plusSeconds(1));
        assertThat(OutboxRetryPolicy.nextAttemptAt(now, 2, base, max)).isEqualTo(now.plusSeconds(2));
        assertThat(OutboxRetryPolicy.nextAttemptAt(now, 3, base, max)).isEqualTo(now.plusSeconds(4));
        assertThat(OutboxRetryPolicy.nextAttemptAt(now, 10, base, max)).isEqualTo(now.plusSeconds(60));
    }
}
