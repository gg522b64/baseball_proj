package com.baseball.ticket.outbox;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * 일시 오류·알 수 없는 오류는 재시도하고, 확인된 형식 오류만 격리 후보로 본다.
 */
public final class KafkaConsumerErrorClassifier {

    public enum Kind {
        TRANSIENT,
        ISOLATION_CANDIDATE
    }

    private KafkaConsumerErrorClassifier() {
    }

    public static Kind classify(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof KafkaEventProcessingException processingException) {
                return processingException.isIsolationCandidate()
                        ? Kind.ISOLATION_CANDIDATE
                        : Kind.TRANSIENT;
            }
            if (current instanceof TransientDataAccessException
                    || current instanceof DataAccessException
                    || current instanceof TransactionException) {
                return Kind.TRANSIENT;
            }
            current = current.getCause();
        }
        return Kind.TRANSIENT;
    }
}
