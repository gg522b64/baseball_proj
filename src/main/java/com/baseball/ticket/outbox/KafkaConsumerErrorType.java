package com.baseball.ticket.outbox;

public enum KafkaConsumerErrorType {
    INVALID_ENVELOPE,
    UNSUPPORTED_EVENT_VERSION,
    UNSUPPORTED_EVENT_TYPE,
    UNSUPPORTED_AGGREGATE_TYPE,
    INVALID_PAYLOAD
}
