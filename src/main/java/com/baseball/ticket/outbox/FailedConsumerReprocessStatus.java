package com.baseball.ticket.outbox;

public enum FailedConsumerReprocessStatus {
    NONE,
    SUCCEEDED,
    FAILED
}
