package com.baseball.ticket.team.dto;

import jakarta.validation.constraints.NotNull;

public record AssignHomeStadiumRequest(
        @NotNull(message = "경기장 ID는 필수입니다.")
        Long stadiumId
) {
}
