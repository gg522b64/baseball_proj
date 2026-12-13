package com.baseball.ticket.seat.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record BulkSeatRegistrationRequest(
        @NotNull(message = "범위 목록은 필수입니다.")
        @Valid
        List<@NotNull(message = "범위 항목은 필수입니다.") SeatRangeRequest> ranges
) {
}
