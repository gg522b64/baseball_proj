package com.baseball.ticket.team.dto;

import java.time.Instant;

public record TeamResponse(
        Long id,
        String name,
        Long homeStadiumId,
        Instant createdAt
) {
}
