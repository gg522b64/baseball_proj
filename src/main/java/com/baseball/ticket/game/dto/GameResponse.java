package com.baseball.ticket.game.dto;

import java.time.Instant;
import java.util.List;

public record GameResponse(
        Long id,
        Long homeTeamId,
        Long awayTeamId,
        Long stadiumId,
        Instant startsAt,
        Instant salesStartsAt,
        Instant createdAt,
        List<SectionPriceResponse> sectionPrices
) {
}
