package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;

class KafkaConsumerErrorClassifierTest {

    @Test
    void classifiesEnvelopeAndVersionErrorsAsIsolationCandidates() {
        assertThat(KafkaConsumerErrorClassifier.classify(
                KafkaEventProcessingException.isolationCandidate(
                        KafkaConsumerErrorType.INVALID_ENVELOPE,
                        "Kafka event is not valid JSON"
                )
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.ISOLATION_CANDIDATE);

        assertThat(KafkaConsumerErrorClassifier.classify(
                KafkaEventProcessingException.isolationCandidate(
                        KafkaConsumerErrorType.UNSUPPORTED_EVENT_VERSION,
                        "Unsupported event version: 2"
                )
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.ISOLATION_CANDIDATE);
    }

    @Test
    void keepsDataMismatchAndUnknownErrorsRetryable() {
        assertThat(KafkaConsumerErrorClassifier.classify(
                new KafkaEventProcessingException("Reservation not found: 10")
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.TRANSIENT);

        assertThat(KafkaConsumerErrorClassifier.classify(
                new IllegalStateException("Simulated consumer failure after business writes")
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.TRANSIENT);

        assertThat(KafkaConsumerErrorClassifier.classify(
                new DataAccessResourceFailureException("db down")
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.TRANSIENT);

        assertThat(KafkaConsumerErrorClassifier.classify(
                new TransientDataAccessResourceException("tx conflict")
        )).isEqualTo(KafkaConsumerErrorClassifier.Kind.TRANSIENT);
    }
}
