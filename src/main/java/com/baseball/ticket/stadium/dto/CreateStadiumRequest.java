package com.baseball.ticket.stadium.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateStadiumRequest(
        @NotBlank(message = "경기장 이름은 필수입니다.")
        @Size(max = 100, message = "경기장 이름은 100자 이하여야 합니다.")
        String name,

        @NotBlank(message = "도시는 필수입니다.")
        @Size(max = 100, message = "도시는 100자 이하여야 합니다.")
        String city,

        @Positive(message = "기준 수용 좌석 수는 1 이상이어야 합니다.")
        Integer referenceCapacity
) {
}
