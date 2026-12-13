package com.baseball.ticket.stadium.dto;

import java.time.Instant;

public record StadiumResponse(
        Long id,
        String name,
        String city,
        Integer referenceCapacity,
        Instant createdAt
) {
}
