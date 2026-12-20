package com.baseball.ticket.outbox;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * 발행 실패·발행 후 DB 갱신 실패를 재현하기 위한 지점이다.
 * 운영 요청에서는 아무 일도 하지 않는다.
 */
@Component
public class OutboxPublisherProbe {

    private final AtomicBoolean failNextSend = new AtomicBoolean(false);
    private final AtomicBoolean failAfterSend = new AtomicBoolean(false);

    public void failNextSend() {
        failNextSend.set(true);
    }

    public void failAfterSend() {
        failAfterSend.set(true);
    }

    public void reset() {
        failNextSend.set(false);
        failAfterSend.set(false);
    }

    public void beforeSend() {
        if (failNextSend.compareAndSet(true, false)) {
            throw new IllegalStateException("Simulated Kafka send failure");
        }
    }

    public void afterSend() {
        if (failAfterSend.compareAndSet(true, false)) {
            throw new IllegalStateException("Simulated failure after Kafka send before PUBLISHED");
        }
    }
}
