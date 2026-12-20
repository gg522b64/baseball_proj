package com.baseball.ticket.game.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record SectionPriceRequest(
        @NotNull(message = "구역 ID는 필수입니다.")
        Long sectionId,

        @NotNull(message = "가격은 필수입니다.")
        @Positive(message = "가격은 0보다 커야 합니다.")
        Integer price
) {
}
