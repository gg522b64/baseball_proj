package com.baseball.ticket.outbox;

/**
 * Consumer 처리 실패. 격리 후보와 재시도 대상을 구분한다.
 * 기본 생성자는 DB 정합성 오류처럼 자동 격리하지 않는 재시도 대상이다.
 */
public class KafkaEventProcessingException extends RuntimeException {

    private final boolean isolationCandidate;
    private final KafkaConsumerErrorType errorType;

    public KafkaEventProcessingException(String message) {
        this(message, null, false, null);
    }

    public KafkaEventProcessingException(String message, Throwable cause) {
        this(message, cause, false, null);
    }

    private KafkaEventProcessingException(
            String message,
            Throwable cause,
            boolean isolationCandidate,
            KafkaConsumerErrorType errorType
    ) {
        super(message, cause);
        this.isolationCandidate = isolationCandidate;
        this.errorType = errorType;
    }

    public static KafkaEventProcessingException isolationCandidate(KafkaConsumerErrorType errorType, String message) {
        return new KafkaEventProcessingException(message, null, true, errorType);
    }

    public static KafkaEventProcessingException isolationCandidate(
            KafkaConsumerErrorType errorType,
            String message,
            Throwable cause
    ) {
        return new KafkaEventProcessingException(message, cause, true, errorType);
    }

    public boolean isIsolationCandidate() {
        return isolationCandidate;
    }

    public KafkaConsumerErrorType getErrorType() {
        return errorType;
    }
}
