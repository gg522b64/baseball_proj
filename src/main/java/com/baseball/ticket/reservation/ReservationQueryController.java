package com.baseball.ticket.reservation;

import java.util.List;

import com.baseball.ticket.auth.AuthenticatedUser;
import com.baseball.ticket.reservation.dto.ReservationQueryResponse;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservations")
public class ReservationQueryController {

    private final ReservationQueryService reservationQueryService;

    public ReservationQueryController(ReservationQueryService reservationQueryService) {
        this.reservationQueryService = reservationQueryService;
    }

    @GetMapping
    public List<ReservationQueryResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return reservationQueryService.listMine(user.userId());
    }

    @GetMapping("/{reservationId}")
    public ReservationQueryResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long reservationId
    ) {
        return reservationQueryService.getMine(user.userId(), reservationId);
    }
}
