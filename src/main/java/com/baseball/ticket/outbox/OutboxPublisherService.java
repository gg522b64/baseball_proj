package com.baseball.ticket.outbox;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.time.DatabaseClock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxPublisherService {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherService.class);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxPublisherProperties properties;
    private final OutboxPublisherProbe probe;
    private final DatabaseClock databaseClock;
    private final EntityManager entityManager;
    private final OutboxPublisherService self;

    public OutboxPublisherService(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            OutboxPublisherProperties properties,
            OutboxPublisherProbe probe,
            DatabaseClock databaseClock,
            EntityManager entityManager,
            @Lazy OutboxPublisherService self
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.probe = probe;
        this.databaseClock = databaseClock;
        this.entityManager = entityManager;
        this.self = self;
    }

    public int publishDueEvents() {
        int published = 0;
        for (int i = 0; i < properties.getBatchSize(); i++) {
            PublishResult result = self.publishOne();
            if (result == PublishResult.EMPTY) {
                break;
            }
            if (result == PublishResult.PUBLISHED) {
                published++;
            }
        }
        return published;
    }

    /**
     * 한 이벤트를 SKIP LOCKED로 선점한 뒤 Kafka ack를 확인하고 PUBLISHED로 바꾼다.
     * 트랜잭션이 롤백되면 행 잠금이 풀리고 이벤트는 PENDING으로 남는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PublishResult publishOne() {
        OutboxEvent event = outboxEventRepository.findNextPendingForUpdateSkipLocked().orElse(null);
        if (event == null) {
            return PublishResult.EMPTY;
        }
        entityManager.refresh(event);
        if (event.getPublishStatus() != OutboxPublishStatus.PENDING) {
            return PublishResult.SKIPPED;
        }

        Instant now = databaseClock.now();
        try {
            probe.beforeSend();
            String topic = OutboxEventEnvelope.topicOf(event, properties);
            String key = String.valueOf(event.getAggregateId());
            String value = OutboxEventEnvelope.toJson(event);
            kafkaTemplate.send(topic, key, value)
                    .get(properties.getPublishTimeout().toMillis(), TimeUnit.MILLISECONDS);
            probe.afterSend();
            event.markPublished(databaseClock.now());
            outboxEventRepository.saveAndFlush(event);
            return PublishResult.PUBLISHED;
        } catch (Exception ex) {
            log.warn("Outbox publish failed. eventId={}, eventType={}", event.getId(), event.getEventType());
            event.recordFailure(OutboxRetryPolicy.nextAttemptAt(
                    now,
                    event.getAttemptCount() + 1,
                    properties.getRetryBaseDelay(),
                    properties.getRetryMaxDelay()
            ));
            outboxEventRepository.saveAndFlush(event);
            return PublishResult.FAILED;
        }
    }

    public enum PublishResult {
        EMPTY,
        PUBLISHED,
        FAILED,
        SKIPPED
    }
}
