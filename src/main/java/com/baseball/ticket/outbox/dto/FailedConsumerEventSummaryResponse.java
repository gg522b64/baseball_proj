package com.baseball.ticket.outbox.dto;

import java.time.Instant;
import java.util.UUID;

import com.baseball.ticket.outbox.FailedConsumerEvent;
import com.baseball.ticket.outbox.FailedConsumerEventStatus;
import com.baseball.ticket.outbox.FailedConsumerReprocessStatus;
import com.baseball.ticket.outbox.KafkaConsumerErrorType;

public record FailedConsumerEventSummaryResponse(
        Long id,
        String topic,
        Integer partitionId,
        Long recordOffset,
        String consumerName,
        UUID eventId,
        KafkaConsumerErrorType errorType,
        String errorReason,
        Integer attemptCount,
        FailedConsumerEventStatus status,
        Instant firstFailedAt,
        Instant isolatedAt,
        FailedConsumerReprocessStatus reprocessStatus,
        String reprocessResult,
        Instant reprocessedAt
) {

    public static FailedConsumerEventSummaryResponse from(FailedConsumerEvent event) {
        return new FailedConsumerEventSummaryResponse(
                event.getId(),
                event.getTopic(),
                event.getPartitionId(),
                event.getRecordOffset(),
                event.getConsumerName(),
                event.getEventId(),
                event.getErrorType(),
                event.getErrorReason(),
                event.getAttemptCount(),
                event.getStatus(),
                event.getFirstFailedAt(),
                event.getIsolatedAt(),
                event.getReprocessStatus(),
                event.getReprocessResult(),
                event.getReprocessedAt()
        );
    }
}
