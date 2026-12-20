package com.baseball.ticket.notification.dto;

import java.time.Instant;
import java.util.UUID;

import com.baseball.ticket.notification.Notification;

public record NotificationResponse(
        Long id,
        UUID eventId,
        String message,
        Instant createdAt
) {
    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getEventId(),
                notification.getMessage(),
                notification.getCreatedAt()
        );
    }
}
