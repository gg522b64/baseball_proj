package com.baseball.ticket.reservation.dto;

import java.time.Instant;

import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.refund.RefundStatus;
import com.baseball.ticket.reservation.ReservationStatus;

public record CancellationResponse(
        Long reservationId,
        ReservationStatus reservationStatus,
        GameSeatStatus seatStatus,
        Long paymentId,
        Long refundId,
        RefundStatus refundStatus,
        Instant cancelledAt,
        Instant refundRequestedAt
) {
}
