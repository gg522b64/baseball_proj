package com.baseball.ticket.auth.dto;

import com.baseball.ticket.user.UserRole;

public record MeResponse(
        Long id,
        String email,
        UserRole role
) {
}
