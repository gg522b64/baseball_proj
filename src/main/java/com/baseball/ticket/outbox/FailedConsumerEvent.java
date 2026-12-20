package com.baseball.ticket.outbox;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "failed_consumer_events")
public class FailedConsumerEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic", nullable = false, length = 200)
    private String topic;

    @Column(name = "partition_id", nullable = false)
    private Integer partitionId;

    @Column(name = "record_offset", nullable = false)
    private Long recordOffset;

    @Column(name = "consumer_name", nullable = false, length = 100)
    private String consumerName;

    @Column(name = "event_id")
    private UUID eventId;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_type", nullable = false, length = 50)
    private KafkaConsumerErrorType errorType;

    @Column(name = "error_reason", nullable = false, length = 1000)
    private String errorReason;

    @Column(name = "attempt_count", nullable = false)
    private Integer attemptCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private FailedConsumerEventStatus status;

    @Column(name = "first_failed_at", nullable = false)
    private Instant firstFailedAt;

    @Column(name = "isolated_at")
    private Instant isolatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "reprocess_status", nullable = false, length = 20)
    private FailedConsumerReprocessStatus reprocessStatus;

    @Column(name = "reprocess_result", length = 1000)
    private String reprocessResult;

    @Column(name = "reprocessed_at")
    private Instant reprocessedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FailedConsumerEvent() {
    }

    public FailedConsumerEvent(
            String topic,
            int partitionId,
            long recordOffset,
            String consumerName,
            UUID eventId,
            String payload,
            KafkaConsumerErrorType errorType,
            String errorReason,
            Instant failedAt
    ) {
        this.topic = topic;
        this.partitionId = partitionId;
        this.recordOffset = recordOffset;
        this.consumerName = consumerName;
        this.eventId = eventId;
        this.payload = payload;
        this.errorType = errorType;
        this.errorReason = errorReason;
        this.attemptCount = 1;
        this.status = FailedConsumerEventStatus.RETRYING;
        this.firstFailedAt = failedAt;
        this.reprocessStatus = FailedConsumerReprocessStatus.NONE;
        this.createdAt = failedAt;
        this.updatedAt = failedAt;
    }

    public void recordRetry(KafkaConsumerErrorType errorType, String errorReason, UUID eventId, Instant now) {
        this.attemptCount = this.attemptCount + 1;
        this.errorType = errorType;
        this.errorReason = errorReason;
        if (this.eventId == null) {
            this.eventId = eventId;
        }
        this.updatedAt = now;
    }

    public void isolate(Instant isolatedAt) {
        this.status = FailedConsumerEventStatus.ISOLATED;
        this.isolatedAt = isolatedAt;
        this.updatedAt = isolatedAt;
    }

    public void replacePayload(String payload, Instant now) {
        this.payload = payload;
        this.updatedAt = now;
    }

    public void markReprocessSucceeded(Instant now) {
        this.reprocessStatus = FailedConsumerReprocessStatus.SUCCEEDED;
        this.reprocessResult = "REPROCESSED";
        this.reprocessedAt = now;
        this.updatedAt = now;
    }

    public void markReprocessFailed(String result, Instant now) {
        this.reprocessStatus = FailedConsumerReprocessStatus.FAILED;
        this.reprocessResult = result;
        this.reprocessedAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getTopic() {
        return topic;
    }

    public Integer getPartitionId() {
        return partitionId;
    }

    public Long getRecordOffset() {
        return recordOffset;
    }

    public String getConsumerName() {
        return consumerName;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getPayload() {
        return payload;
    }

    public KafkaConsumerErrorType getErrorType() {
        return errorType;
    }

    public String getErrorReason() {
        return errorReason;
    }

    public Integer getAttemptCount() {
        return attemptCount;
    }

    public FailedConsumerEventStatus getStatus() {
        return status;
    }

    public Instant getFirstFailedAt() {
        return firstFailedAt;
    }

    public Instant getIsolatedAt() {
        return isolatedAt;
    }

    public FailedConsumerReprocessStatus getReprocessStatus() {
        return reprocessStatus;
    }

    public String getReprocessResult() {
        return reprocessResult;
    }

    public Instant getReprocessedAt() {
        return reprocessedAt;
    }
}
