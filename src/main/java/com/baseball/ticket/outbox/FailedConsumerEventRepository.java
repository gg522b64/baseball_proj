package com.baseball.ticket.outbox;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FailedConsumerEventRepository extends JpaRepository<FailedConsumerEvent, Long> {

    Optional<FailedConsumerEvent> findByTopicAndPartitionIdAndRecordOffset(
            String topic,
            Integer partitionId,
            Long recordOffset
    );

    @Query(value = """
            SELECT * FROM failed_consumer_events
            WHERE topic = :topic
              AND partition_id = :partitionId
              AND record_offset = :recordOffset
            FOR UPDATE
            """, nativeQuery = true)
    Optional<FailedConsumerEvent> findByRecordForUpdate(
            @Param("topic") String topic,
            @Param("partitionId") int partitionId,
            @Param("recordOffset") long recordOffset
    );

    @Query(value = "SELECT * FROM failed_consumer_events WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<FailedConsumerEvent> findByIdForUpdate(@Param("id") long id);

    List<FailedConsumerEvent> findAllByOrderByIdDesc();

    long countByStatus(FailedConsumerEventStatus status);

    long countByStatusAndReprocessStatus(
            FailedConsumerEventStatus status,
            FailedConsumerReprocessStatus reprocessStatus
    );

    long countByReprocessStatus(FailedConsumerReprocessStatus reprocessStatus);
}
