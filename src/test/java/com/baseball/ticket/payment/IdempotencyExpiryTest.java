package com.baseball.ticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class IdempotencyExpiryTest {

    @Test
    void retentionEndsAtNextKstMidnightAndExactMidnightIsExpired() {
        Instant completedAt = ZonedDateTime.of(2026, 12, 20, 23, 30, 0, 0, IdempotencyExpiry.KST).toInstant();
        Instant expiresAt = IdempotencyExpiry.expiresAt(completedAt);

        assertThat(expiresAt).isEqualTo(ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, IdempotencyExpiry.KST).toInstant());
        assertThat(IdempotencyExpiry.isExpired(expiresAt.minusNanos(1), expiresAt)).isFalse();
        assertThat(IdempotencyExpiry.isExpired(expiresAt, expiresAt)).isTrue();
    }
}
