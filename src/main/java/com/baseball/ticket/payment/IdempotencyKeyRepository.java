package com.baseball.ticket.payment;

import java.time.Instant;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM IdempotencyKey k WHERE k.idempotencyKey = :key")
    Optional<IdempotencyKey> findByIdForUpdate(@Param("key") String key);

    long deleteAllByExpiresAtLessThanEqual(Instant referenceTime);
}
