package com.baseball.ticket.game.dto;

public record GameSeatResponse(
        Long seatId,
        String sectionCode,
        String rowLabel,
        Integer seatNumber,
        boolean onSale,
        Integer price,
        String gameSeatStatus,
        boolean reservable
) {
}
