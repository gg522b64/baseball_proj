package com.baseball.ticket.game.dto;

import java.time.Instant;
import java.util.List;

public record PublicGameResponse(
        Long id,
        Long homeTeamId,
        String homeTeamName,
        Long awayTeamId,
        String awayTeamName,
        Long stadiumId,
        String stadiumName,
        String stadiumCity,
        Instant startsAt,
        Instant salesStartsAt,
        List<PublicSectionPriceResponse> sectionPrices
) {
}
