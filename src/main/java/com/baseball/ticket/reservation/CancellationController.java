package com.baseball.ticket.reservation;

import com.baseball.ticket.auth.AuthenticatedUser;
import com.baseball.ticket.reservation.dto.CancellationResponse;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservations/{reservationId}/cancellations")
public class CancellationController {

    private final CancellationService cancellationService;

    public CancellationController(CancellationService cancellationService) {
        this.cancellationService = cancellationService;
    }

    @PostMapping
    public CancellationResponse cancel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long reservationId,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return cancellationService.cancel(user.userId(), reservationId, idempotencyKey);
    }
}
