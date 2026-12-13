package com.baseball.ticket.auth;

import com.baseball.ticket.user.UserRole;

public record AuthenticatedUser(
        Long userId,
        String email,
        UserRole role
) {
}
