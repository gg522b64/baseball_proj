package com.baseball.ticket.seat.dto;

public record SeatRegistrationItemResponse(
        int rangeIndex,
        String sectionCode,
        String rowLabel,
        int seatNumber,
        String outcome,
        String reason
) {
}
