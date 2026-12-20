package com.baseball.ticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class CardExpiryPolicyTest {

    @Test
    void cardRemainsValidThroughEndOfExpiryDateInKst() {
        LocalDate expiresOn = LocalDate.of(2026, 12, 20);
        var lastMoment = ZonedDateTime.of(2026, 12, 20, 23, 59, 59, 0, CardExpiryPolicy.KST).toInstant();
        var nextDay = ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, CardExpiryPolicy.KST).toInstant();

        assertThat(CardExpiryPolicy.isExpired(lastMoment, expiresOn)).isFalse();
        assertThat(CardExpiryPolicy.isExpired(nextDay, expiresOn)).isTrue();
    }
}
