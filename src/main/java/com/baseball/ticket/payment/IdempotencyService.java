package com.baseball.ticket.payment;

import java.time.Instant;
import java.util.Optional;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 결제·취소 공통 멱등 키 점유.
 * 키 원문을 PK로 두고, 완료일 다음 날 00:00 KST에 보존을 끝낸다.
 */
@Service
public class IdempotencyService {

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final DatabaseClock databaseClock;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    public IdempotencyService(
            IdempotencyKeyRepository idempotencyKeyRepository,
            DatabaseClock databaseClock,
            JdbcTemplate jdbcTemplate,
            EntityManager entityManager
    ) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.databaseClock = databaseClock;
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
    }

    public String normalizeKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 255) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "멱등 키가 올바르지 않습니다.");
        }
        return idempotencyKey.trim();
    }

    public Claim claim(
            String key,
            Long userId,
            Long reservationId,
            IdempotencyOperationType operationType,
            String requestHash
    ) {
        Instant now = databaseClock.now();
        Optional<IdempotencyKey> existing = idempotencyKeyRepository.findByIdForUpdate(key);
        if (existing.isPresent()) {
            IdempotencyKey locked = existing.get();
            entityManager.refresh(locked);
            if (locked.getProcessingStatus() == IdempotencyProcessingStatus.COMPLETED
                    && IdempotencyExpiry.isExpired(now, locked.getExpiresAt())) {
                idempotencyKeyRepository.delete(locked);
                idempotencyKeyRepository.flush();
                entityManager.clear();
            } else {
                return resolveExisting(locked, userId, reservationId, operationType, requestHash);
            }
        }

        insertProcessing(key, userId, reservationId, operationType, requestHash);
        IdempotencyKey claimed = idempotencyKeyRepository.findByIdForUpdate(key)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR));
        entityManager.refresh(claimed);
        if (claimed.getProcessingStatus() == IdempotencyProcessingStatus.PROCESSING
                && sameRequest(claimed, userId, reservationId, operationType, requestHash)) {
            return new Claim(claimed, false);
        }
        return resolveExisting(claimed, userId, reservationId, operationType, requestHash);
    }

    public void complete(IdempotencyKey key, Instant completedAt) {
        if (key.getProcessingStatus() == IdempotencyProcessingStatus.COMPLETED) {
            return;
        }
        key.complete(completedAt, IdempotencyExpiry.expiresAt(completedAt));
        idempotencyKeyRepository.saveAndFlush(key);
    }

    private Claim resolveExisting(
            IdempotencyKey locked,
            Long userId,
            Long reservationId,
            IdempotencyOperationType operationType,
            String requestHash
    ) {
        if (!sameRequest(locked, userId, reservationId, operationType, requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_MISMATCH);
        }
        if (locked.getProcessingStatus() == IdempotencyProcessingStatus.PROCESSING) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_IN_PROGRESS);
        }
        return new Claim(locked, true);
    }

    private boolean sameRequest(
            IdempotencyKey locked,
            Long userId,
            Long reservationId,
            IdempotencyOperationType operationType,
            String requestHash
    ) {
        return locked.getUserId().equals(userId)
                && locked.getReservationId().equals(reservationId)
                && locked.getOperationType() == operationType
                && locked.getRequestHash().equals(requestHash);
    }

    private void insertProcessing(
            String key,
            Long userId,
            Long reservationId,
            IdempotencyOperationType operationType,
            String requestHash
    ) {
        jdbcTemplate.update("""
                INSERT INTO idempotency_keys (
                    idempotency_key, user_id, reservation_id, operation_type,
                    request_hash, processing_status, created_at
                ) VALUES (?, ?, ?, ?, ?, 'PROCESSING', clock_timestamp())
                ON CONFLICT (idempotency_key) DO NOTHING
                """, key, userId, reservationId, operationType.name(), requestHash);
    }

    public record Claim(IdempotencyKey key, boolean replay) {
    }
}
