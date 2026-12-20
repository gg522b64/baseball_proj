package com.baseball.ticket.payment;

import java.time.Instant;
import java.time.ZoneId;

/**
 * 멱등 키 보존은 처리 완료일 다음 날 00:00 KST에 끝난다.
 */
public final class IdempotencyExpiry {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private IdempotencyExpiry() {
    }

    public static Instant expiresAt(Instant completedAt) {
        return completedAt.atZone(KST).toLocalDate().plusDays(1).atStartOfDay(KST).toInstant();
    }

    public static boolean isExpired(Instant now, Instant expiresAt) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }
}
