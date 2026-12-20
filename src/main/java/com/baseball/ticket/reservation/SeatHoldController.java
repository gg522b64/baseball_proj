package com.baseball.ticket.reservation;

import com.baseball.ticket.auth.AuthenticatedUser;
import com.baseball.ticket.reservation.dto.HoldResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/seats/{seatId}/holds")
public class SeatHoldController {

    private final SeatHoldService seatHoldService;

    public SeatHoldController(SeatHoldService seatHoldService) {
        this.seatHoldService = seatHoldService;
    }

    @PostMapping
    public ResponseEntity<HoldResponse> hold(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long gameId,
            @PathVariable Long seatId
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(seatHoldService.hold(user.userId(), gameId, seatId));
    }
}
