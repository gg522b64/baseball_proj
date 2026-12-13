package com.baseball.ticket.seat.dto;

import java.util.List;

public record BulkSeatRegistrationResponse(
        int requestCount,
        int successCount,
        int duplicateCount,
        int failureCount,
        int limitQuantity,
        List<SeatRegistrationItemResponse> seats,
        List<SeatRegistrationFailureResponse> failures
) {
}
