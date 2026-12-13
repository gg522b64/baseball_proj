package com.baseball.ticket.seat.dto;

public record SeatRegistrationFailureResponse(
        int rangeIndex,
        String sectionCode,
        String rowLabel,
        Integer seatFrom,
        Integer seatTo,
        String reason
) {
}
