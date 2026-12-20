package com.baseball.ticket.payment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 카드 유효기간은 KST 날짜의 마지막까지 유효하다.
 */
public final class CardExpiryPolicy {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private CardExpiryPolicy() {
    }

    public static boolean isExpired(Instant now, LocalDate expiresOn) {
        LocalDate todayKst = now.atZone(KST).toLocalDate();
        return todayKst.isAfter(expiresOn);
    }
}
