package com.baseball.ticket.payment.dto;

import java.time.Instant;
import java.time.LocalDate;

import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.TestCard;

public record CardResponse(
        Long id,
        String alias,
        String numberLast4,
        LocalDate expiresOn,
        CardBrand brand,
        Instant createdAt
) {
    public static CardResponse from(TestCard card) {
        return new CardResponse(
                card.getId(),
                card.getAlias(),
                card.getNumberLast4(),
                card.getExpiresOn(),
                card.getBrand(),
                card.getCreatedAt()
        );
    }
}
