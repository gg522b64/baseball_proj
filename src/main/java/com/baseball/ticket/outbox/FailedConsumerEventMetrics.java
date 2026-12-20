package com.baseball.ticket.outbox;

public record FailedConsumerEventMetrics(
        long isolatedCount,
        long reprocessPendingCount,
        long reprocessSucceededCount,
        long reprocessFailedCount,
        long retryingCount
) {
}
