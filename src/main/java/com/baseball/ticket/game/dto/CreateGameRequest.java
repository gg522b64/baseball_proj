package com.baseball.ticket.game.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

public record CreateGameRequest(
        @NotNull(message = "홈팀 ID는 필수입니다.")
        Long homeTeamId,

        @NotNull(message = "원정팀 ID는 필수입니다.")
        Long awayTeamId,

        @NotNull(message = "경기장 ID는 필수입니다.")
        Long stadiumId,

        @NotNull(message = "경기 시작 시각은 필수입니다.")
        Instant startsAt,

        @NotEmpty(message = "판매 구역은 최소 1개 필요합니다.")
        @Valid
        List<SectionPriceRequest> sectionPrices
) {
}
