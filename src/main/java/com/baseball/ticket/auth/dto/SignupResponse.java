package com.baseball.ticket.auth.dto;

import java.time.Instant;

import com.baseball.ticket.user.UserRole;

public record SignupResponse(
        Long id,
        String email,
        UserRole role,
        Instant createdAt
) {
}
