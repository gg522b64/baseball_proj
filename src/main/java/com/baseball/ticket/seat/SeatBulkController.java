package com.baseball.ticket.seat;

import jakarta.validation.Valid;

import com.baseball.ticket.seat.dto.BulkSeatRegistrationRequest;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationResponse;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/stadiums/{stadiumId}/seat-registrations")
public class SeatBulkController {

    private final SeatBulkRegistrationService seatBulkRegistrationService;

    public SeatBulkController(SeatBulkRegistrationService seatBulkRegistrationService) {
        this.seatBulkRegistrationService = seatBulkRegistrationService;
    }

    @PostMapping
    public BulkSeatRegistrationResponse register(
            @PathVariable Long stadiumId,
            @Valid @RequestBody BulkSeatRegistrationRequest request
    ) {
        return seatBulkRegistrationService.register(stadiumId, request);
    }
}
