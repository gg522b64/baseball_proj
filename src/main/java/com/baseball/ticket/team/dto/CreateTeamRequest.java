package com.baseball.ticket.team.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTeamRequest(
        @NotBlank(message = "구단명은 필수입니다.")
        @Size(max = 100, message = "구단명은 100자 이하여야 합니다.")
        String name
) {
}
