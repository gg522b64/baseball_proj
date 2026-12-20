package com.baseball.ticket.outbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findAllByPublishStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
            OutboxPublishStatus publishStatus,
            Instant referenceTime,
            Pageable pageable
    );

    @Query(value = """
            SELECT * FROM outbox_events
            WHERE publish_status = 'PENDING'
              AND next_attempt_at <= clock_timestamp()
            ORDER BY next_attempt_at ASC, created_at ASC, id ASC
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<OutboxEvent> findNextPendingForUpdateSkipLocked();
}
