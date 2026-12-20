package com.baseball.ticket.reservation.dto;

import java.time.Instant;

import com.baseball.ticket.reservation.ReservationStatus;

public record HoldResponse(
        Long reservationId,
        Long gameId,
        Long seatId,
        Long gameSeatId,
        ReservationStatus status,
        Integer priceSnapshot,
        Instant heldAt,
        Instant holdExpiresAt
) {
}
