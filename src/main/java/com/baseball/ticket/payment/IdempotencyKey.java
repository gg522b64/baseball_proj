package com.baseball.ticket.payment;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "idempotency_keys")
public class IdempotencyKey implements Persistable<String> {

    @Id
    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "reservation_id", nullable = false)
    private Long reservationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 30)
    private IdempotencyOperationType operationType;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, length = 20)
    private IdempotencyProcessingStatus processingStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Transient
    private boolean isNew = true;

    protected IdempotencyKey() {
    }

    public IdempotencyKey(
            String idempotencyKey,
            Long userId,
            Long reservationId,
            IdempotencyOperationType operationType,
            String requestHash
    ) {
        this.idempotencyKey = idempotencyKey;
        this.userId = userId;
        this.reservationId = reservationId;
        this.operationType = operationType;
        this.requestHash = requestHash;
        this.processingStatus = IdempotencyProcessingStatus.PROCESSING;
        this.createdAt = Instant.now();
    }

    @Override
    public String getId() {
        return idempotencyKey;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getReservationId() {
        return reservationId;
    }

    public IdempotencyOperationType getOperationType() {
        return operationType;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public IdempotencyProcessingStatus getProcessingStatus() {
        return processingStatus;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void complete(Instant completedAt, Instant expiresAt) {
        if (this.processingStatus != IdempotencyProcessingStatus.PROCESSING) {
            throw new IllegalStateException("Only PROCESSING keys can complete");
        }
        this.processingStatus = IdempotencyProcessingStatus.COMPLETED;
        this.completedAt = completedAt;
        this.expiresAt = expiresAt;
    }
}
