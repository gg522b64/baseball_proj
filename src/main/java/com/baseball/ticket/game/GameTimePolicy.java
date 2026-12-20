package com.baseball.ticket.game;

import java.time.Duration;
import java.time.Instant;

/**
 * 경기 등록·조회·선점에 쓰는 시간 경계.
 * 등록은 {@code validatedAt < salesStartsAt},
 * 신규 선점은 {@code salesStartsAt <= now < startsAt},
 * 선점 유효는 {@code now <= holdExpiresAt},
 * 취소 가능은 {@code now <= startsAt - 2시간}이다.
 */
public final class GameTimePolicy {

    public static final Duration HOLD_DURATION = Duration.ofMinutes(5);
    public static final Duration CANCEL_CUTOFF = Duration.ofHours(2);

    private GameTimePolicy() {
    }

    public static boolean canRegister(Instant validatedAt, Instant salesStartsAt) {
        return validatedAt.isBefore(salesStartsAt);
    }

    public static boolean isHoldWindowOpen(Instant now, Instant salesStartsAt, Instant startsAt) {
        return !now.isBefore(salesStartsAt) && now.isBefore(startsAt);
    }

    public static Instant holdExpiresAt(Instant heldAt) {
        return heldAt.plus(HOLD_DURATION);
    }

    public static boolean isHoldExpired(Instant now, Instant holdExpiresAt) {
        return now.isAfter(holdExpiresAt);
    }

    public static Instant cancelDeadline(Instant startsAt) {
        return startsAt.minus(CANCEL_CUTOFF);
    }

    public static boolean isCancelOpen(Instant now, Instant startsAt) {
        return !now.isAfter(cancelDeadline(startsAt));
    }
}
