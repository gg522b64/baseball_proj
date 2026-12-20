package com.baseball.ticket.outbox;

import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 업무 처리 성공 또는 격리 커밋이 끝난 뒤에만 Listener가 acknowledgment 한다.
 */
@Service
public class KafkaConsumerDispatchService {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerDispatchService.class);

    private final ReservationConfirmedConsumerService reservationConfirmedConsumerService;
    private final RefundRequestedConsumerService refundRequestedConsumerService;
    private final FailedConsumerEventIsolationService isolationService;
    private final KafkaConsumerProperties properties;
    private final KafkaConsumerProbe probe;

    public KafkaConsumerDispatchService(
            ReservationConfirmedConsumerService reservationConfirmedConsumerService,
            RefundRequestedConsumerService refundRequestedConsumerService,
            FailedConsumerEventIsolationService isolationService,
            KafkaConsumerProperties properties,
            KafkaConsumerProbe probe
    ) {
        this.reservationConfirmedConsumerService = reservationConfirmedConsumerService;
        this.refundRequestedConsumerService = refundRequestedConsumerService;
        this.isolationService = isolationService;
        this.properties = properties;
        this.probe = probe;
    }

    public void consumeReservationConfirmed(String topic, int partition, long offset, String payload) {
        dispatch(
                topic,
                partition,
                offset,
                payload,
                ReservationConfirmedConsumerService.CONSUMER_NAME,
                reservationConfirmedConsumerService::consume
        );
    }

    public void consumeRefundRequested(String topic, int partition, long offset, String payload) {
        dispatch(
                topic,
                partition,
                offset,
                payload,
                RefundRequestedConsumerService.CONSUMER_NAME,
                refundRequestedConsumerService::consume
        );
    }

    private void dispatch(
            String topic,
            int partition,
            long offset,
            String payload,
            String consumerName,
            Consumer<String> businessConsume
    ) {
        if (isolationService.alreadyIsolated(topic, partition, offset)) {
            log.info(
                    "Skip already isolated consumer record. topic={} partition={} offset={} consumer={}",
                    topic,
                    partition,
                    offset,
                    consumerName
            );
            return;
        }

        try {
            businessConsume.accept(payload);
        } catch (RuntimeException ex) {
            handleFailure(topic, partition, offset, payload, consumerName, ex);
        }
    }

    private void handleFailure(
            String topic,
            int partition,
            long offset,
            String payload,
            String consumerName,
            RuntimeException error
    ) {
        KafkaConsumerErrorClassifier.Kind kind = KafkaConsumerErrorClassifier.classify(error);
        if (kind != KafkaConsumerErrorClassifier.Kind.ISOLATION_CANDIDATE
                || !(rootProcessingException(error) instanceof KafkaEventProcessingException processingException)) {
            log.warn(
                    "Transient or unclassified consumer failure. topic={} partition={} offset={} consumer={} errorType={}",
                    topic,
                    partition,
                    offset,
                    consumerName,
                    error.getClass().getSimpleName()
            );
            throw error;
        }

        FailedConsumerEvent recorded = isolationService.recordPermanentFailure(
                topic,
                partition,
                offset,
                consumerName,
                payload,
                processingException
        );
        if (recorded.getStatus() == FailedConsumerEventStatus.ISOLATED) {
            return;
        }
        if (recorded.getAttemptCount() < properties.getIsolationRetryLimit()) {
            throw processingException;
        }

        isolationService.isolate(recorded.getId());
        probe.afterIsolationCommit();
    }

    private static KafkaEventProcessingException rootProcessingException(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof KafkaEventProcessingException processingException) {
                return processingException;
            }
            current = current.getCause();
        }
        return null;
    }
}
