package com.baseball.ticket.outbox;

import java.time.Instant;
import java.util.UUID;

import com.baseball.ticket.common.time.DatabaseClock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실패 기록은 업무 트랜잭션과 분리해 커밋한다.
 * 격리 커밋이 끝나기 전에는 Kafka acknowledgment를 하지 않는다.
 */
@Service
public class FailedConsumerEventIsolationService {

    private static final Logger log = LoggerFactory.getLogger(FailedConsumerEventIsolationService.class);

    private final FailedConsumerEventRepository failedConsumerEventRepository;
    private final DatabaseClock databaseClock;
    private final KafkaConsumerProbe probe;

    public FailedConsumerEventIsolationService(
            FailedConsumerEventRepository failedConsumerEventRepository,
            DatabaseClock databaseClock,
            KafkaConsumerProbe probe
    ) {
        this.failedConsumerEventRepository = failedConsumerEventRepository;
        this.databaseClock = databaseClock;
        this.probe = probe;
    }

    @Transactional(readOnly = true)
    public boolean alreadyIsolated(String topic, int partition, long offset) {
        return failedConsumerEventRepository.findByTopicAndPartitionIdAndRecordOffset(topic, partition, offset)
                .filter(event -> event.getStatus() == FailedConsumerEventStatus.ISOLATED)
                .isPresent();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FailedConsumerEvent recordPermanentFailure(
            String topic,
            int partition,
            long offset,
            String consumerName,
            String payload,
            KafkaEventProcessingException error
    ) {
        Instant now = databaseClock.now();
        UUID eventId = KafkaEventEnvelope.tryExtractEventId(payload);
        String reason = sanitizeReason(error.getMessage());
        KafkaConsumerErrorType errorType = error.getErrorType() == null
                ? KafkaConsumerErrorType.INVALID_ENVELOPE
                : error.getErrorType();

        FailedConsumerEvent event = failedConsumerEventRepository
                .findByRecordForUpdate(topic, partition, offset)
                .orElse(null);
        if (event == null) {
            event = failedConsumerEventRepository.saveAndFlush(new FailedConsumerEvent(
                    topic,
                    partition,
                    offset,
                    consumerName,
                    eventId,
                    payload == null ? "" : payload,
                    errorType,
                    reason,
                    now
            ));
        } else if (event.getStatus() == FailedConsumerEventStatus.RETRYING) {
            event.recordRetry(errorType, reason, eventId, now);
            failedConsumerEventRepository.saveAndFlush(event);
        }

        log.warn(
                "Permanent consumer failure recorded. errorType={} topic={} partition={} offset={} consumer={} attempt={} eventId={} status={}",
                event.getErrorType(),
                topic,
                partition,
                offset,
                consumerName,
                event.getAttemptCount(),
                event.getEventId(),
                event.getStatus()
        );
        return event;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FailedConsumerEvent isolate(long id) {
        FailedConsumerEvent event = failedConsumerEventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("Failed consumer event not found: " + id));
        if (event.getStatus() == FailedConsumerEventStatus.ISOLATED) {
            return event;
        }
        probe.beforeIsolationCommit();
        Instant now = databaseClock.now();
        event.isolate(now);
        FailedConsumerEvent saved = failedConsumerEventRepository.saveAndFlush(event);
        log.error(
                "Isolated consumer failure. errorType={} topic={} partition={} offset={} consumer={} attempt={} eventId={}",
                saved.getErrorType(),
                saved.getTopic(),
                saved.getPartitionId(),
                saved.getRecordOffset(),
                saved.getConsumerName(),
                saved.getAttemptCount(),
                saved.getEventId()
        );
        return saved;
    }

    static String sanitizeReason(String message) {
        if (message == null || message.isBlank()) {
            return "Unknown permanent consumer failure";
        }
        String sanitized = message.replaceAll("[\\r\\n]+", " ").trim();
        if (sanitized.length() > 1000) {
            return sanitized.substring(0, 1000);
        }
        return sanitized;
    }
}
