package com.baseball.ticket.game.dto;

public record PublicSectionPriceResponse(
        Long sectionId,
        String sectionCode,
        Integer price
) {
}
