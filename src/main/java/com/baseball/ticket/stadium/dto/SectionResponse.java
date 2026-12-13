package com.baseball.ticket.stadium.dto;

import java.time.Instant;

public record SectionResponse(
        Long id,
        Long stadiumId,
        String code,
        String name,
        Instant createdAt
) {
}
