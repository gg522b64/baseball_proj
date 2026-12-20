package com.baseball.ticket.payment.dto;

import jakarta.validation.constraints.NotNull;

public record PaymentRequest(
        @NotNull(message = "카드 ID는 필수입니다.")
        Long cardId
) {
}
