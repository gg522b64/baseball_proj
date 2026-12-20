package com.baseball.ticket.outbox.dto;

import com.baseball.ticket.outbox.FailedConsumerEvent;

public record FailedConsumerEventDetailResponse(
        FailedConsumerEventSummaryResponse event,
        String payload
) {

    public static FailedConsumerEventDetailResponse from(FailedConsumerEvent event) {
        return new FailedConsumerEventDetailResponse(
                FailedConsumerEventSummaryResponse.from(event),
                event.getPayload()
        );
    }
}
