package com.baseball.ticket.payment;

import jakarta.validation.Valid;

import com.baseball.ticket.auth.AuthenticatedUser;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.PaymentResponse;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservations/{reservationId}/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    public PaymentResponse pay(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long reservationId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PaymentRequest request
    ) {
        return paymentService.pay(user.userId(), reservationId, request.cardId(), idempotencyKey);
    }
}
