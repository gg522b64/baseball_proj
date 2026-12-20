package com.baseball.ticket.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class GameRegistrationServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @Test
    void salesStartIsKstMidnightSevenDaysBeforeGameDate() {
        Instant startsAt = ZonedDateTime.of(2026, 11, 20, 18, 30, 0, 0, KST).toInstant();

        assertThat(GameRegistrationService.salesStartsAt(startsAt))
                .isEqualTo(ZonedDateTime.of(2026, 11, 13, 0, 0, 0, 0, KST).toInstant());
    }

    @Test
    void salesStartUsesGameDateNotOneHundredSixtyEightHours() {
        Instant startsAt = ZonedDateTime.of(2026, 11, 20, 18, 30, 0, 0, KST).toInstant();

        assertThat(GameRegistrationService.salesStartsAt(startsAt))
                .isNotEqualTo(startsAt.minusSeconds(7 * 24 * 60 * 60));
    }

    @Test
    void registrationClosesWhenValidatedAtEqualsSalesStartsAt() {
        Instant salesStartsAt = ZonedDateTime.of(2026, 11, 13, 0, 0, 0, 0, KST).toInstant();

        assertThat(GameTimePolicy.canRegister(salesStartsAt.minusNanos(1), salesStartsAt)).isTrue();
        assertThat(GameTimePolicy.canRegister(salesStartsAt, salesStartsAt)).isFalse();
        assertThat(GameTimePolicy.canRegister(salesStartsAt.plusNanos(1), salesStartsAt)).isFalse();
    }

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
    void salesStartCrossesMonthAndYearBoundaries() {
        Instant marchStart = ZonedDateTime.of(2026, 3, 1, 18, 30, 0, 0, KST).toInstant();
        Instant januaryStart = ZonedDateTime.of(2026, 1, 3, 18, 30, 0, 0, KST).toInstant();

        assertThat(GameRegistrationService.salesStartsAt(marchStart))
                .isEqualTo(ZonedDateTime.of(2026, 2, 22, 0, 0, 0, 0, KST).toInstant());
        assertThat(GameRegistrationService.salesStartsAt(januaryStart))
                .isEqualTo(ZonedDateTime.of(2025, 12, 27, 0, 0, 0, 0, KST).toInstant());
    }
}
