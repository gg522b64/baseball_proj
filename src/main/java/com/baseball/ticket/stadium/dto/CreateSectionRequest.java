package com.baseball.ticket.stadium.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateSectionRequest(
        @NotBlank(message = "구역 코드는 필수입니다.")
        @Size(max = 50, message = "구역 코드는 50자 이하여야 합니다.")
        String code,

        @NotBlank(message = "구역 이름은 필수입니다.")
        @Size(max = 100, message = "구역 이름은 100자 이하여야 합니다.")
        String name
) {
}
