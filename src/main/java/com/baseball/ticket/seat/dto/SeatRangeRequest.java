package com.baseball.ticket.seat.dto;

public record SeatRangeRequest(
        String sectionCode,
        String rowLabel,
        Integer seatFrom,
        Integer seatTo
) {
}
