package com.baseball.ticket.payment.dto;

import java.time.Instant;

import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.reservation.ReservationStatus;

public record PaymentResponse(
        Long paymentId,
        Long reservationId,
        Long cardId,
        Integer amount,
        PaymentStatus paymentStatus,
        String failureReason,
        ReservationStatus reservationStatus,
        GameSeatStatus seatStatus,
        Instant processedAt
) {
}
