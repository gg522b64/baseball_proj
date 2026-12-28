package com.baseball.ticket.reservation.dto;

import java.time.Instant;

import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.refund.RefundStatus;
import com.baseball.ticket.reservation.ReservationStatus;

public record ReservationQueryResponse(
        Long reservationId,
        ReservationStatus status,
        Long gameId,
        Long homeTeamId,
        String homeTeamName,
        Long awayTeamId,
        String awayTeamName,
        Long stadiumId,
        String stadiumName,
        String stadiumCity,
        Instant startsAt,
        Instant salesStartsAt,
        Long seatId,
        Long gameSeatId,
        String sectionCode,
        String sectionName,
        String rowLabel,
        Integer seatNumber,
        String gameSeatStatus,
        Integer priceSnapshot,
        Instant heldAt,
        Instant holdExpiresAt,
        Instant confirmedAt,
        Instant cancelledAt,
        Long paymentId,
        PaymentStatus paymentStatus,
        String paymentFailureReason,
        Long refundId,
        RefundStatus refundStatus,
        Instant refundRequestedAt,
        Instant refundCompletedAt,
        boolean cancellable
) {
}
