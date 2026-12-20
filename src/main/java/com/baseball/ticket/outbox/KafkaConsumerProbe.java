package com.baseball.ticket.outbox;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * DB 처리 실패를 재현하기 위한 지점이다. 운영 요청에서는 아무 일도 하지 않는다.
 */
@Component
public class KafkaConsumerProbe {

    private final AtomicBoolean failAfterBusiness = new AtomicBoolean(false);
    private final AtomicBoolean failBeforeIsolationCommit = new AtomicBoolean(false);
    private final AtomicBoolean failAfterIsolationCommit = new AtomicBoolean(false);

    public void failAfterBusiness() {
        failAfterBusiness.set(true);
    }

    public void failBeforeIsolationCommit() {
        failBeforeIsolationCommit.set(true);
    }

    public void failAfterIsolationCommit() {
        failAfterIsolationCommit.set(true);
    }

    public void reset() {
        failAfterBusiness.set(false);
        failBeforeIsolationCommit.set(false);
        failAfterIsolationCommit.set(false);
    }

    public void afterBusiness() {
        if (failAfterBusiness.get()) {
            throw new IllegalStateException("Simulated consumer failure after business writes");
        }
    }

    public void beforeIsolationCommit() {
        if (failBeforeIsolationCommit.get()) {
            throw new IllegalStateException("Simulated failure before isolation commit");
        }
    }

    public void afterIsolationCommit() {
        if (failAfterIsolationCommit.compareAndSet(true, false)) {
            throw new IllegalStateException("Simulated failure after isolation commit before Kafka ack");
        }
    }
}
