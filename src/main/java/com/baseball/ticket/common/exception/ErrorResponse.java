package com.baseball.ticket.common.exception;

import java.time.Instant;

public record ErrorResponse(
        Instant timestamp,
        String code,
        String message,
        String path
) {
}
