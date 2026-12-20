package com.baseball.ticket.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class GameTimePolicyTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @Test
    void holdWindowOpensAtSalesStartAndClosesAtGameStart() {
        Instant salesStartsAt = ZonedDateTime.of(2026, 11, 13, 0, 0, 0, 0, KST).toInstant();
        Instant startsAt = ZonedDateTime.of(2026, 11, 20, 18, 30, 0, 0, KST).toInstant();

        assertThat(GameTimePolicy.isHoldWindowOpen(salesStartsAt.minusNanos(1), salesStartsAt, startsAt)).isFalse();
        assertThat(GameTimePolicy.isHoldWindowOpen(salesStartsAt, salesStartsAt, startsAt)).isTrue();
        assertThat(GameTimePolicy.isHoldWindowOpen(startsAt.minusNanos(1), salesStartsAt, startsAt)).isTrue();
        assertThat(GameTimePolicy.isHoldWindowOpen(startsAt, salesStartsAt, startsAt)).isFalse();
    }

    @Test
    void holdExpiresOnlyAfterExactExpiryInstant() {
        Instant heldAt = ZonedDateTime.of(2026, 11, 13, 0, 0, 0, 0, KST).toInstant();
        Instant expiresAt = GameTimePolicy.holdExpiresAt(heldAt);

        assertThat(expiresAt).isEqualTo(heldAt.plusSeconds(300));
        assertThat(GameTimePolicy.isHoldExpired(expiresAt, expiresAt)).isFalse();
        assertThat(GameTimePolicy.isHoldExpired(expiresAt.plusNanos(1), expiresAt)).isTrue();
    }

    @Test
    void cancelRemainsOpenAtExactDeadlineAndClosesAfter() {
        Instant startsAt = ZonedDateTime.of(2026, 11, 20, 18, 30, 0, 0, KST).toInstant();
        Instant deadline = GameTimePolicy.cancelDeadline(startsAt);

        assertThat(deadline).isEqualTo(startsAt.minusSeconds(7200));
        assertThat(GameTimePolicy.isCancelOpen(deadline.minusNanos(1), startsAt)).isTrue();
        assertThat(GameTimePolicy.isCancelOpen(deadline, startsAt)).isTrue();
        assertThat(GameTimePolicy.isCancelOpen(deadline.plusNanos(1), startsAt)).isFalse();
    }
}
