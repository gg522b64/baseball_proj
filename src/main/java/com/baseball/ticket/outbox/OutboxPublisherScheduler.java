package com.baseball.ticket.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * PENDING Outbox 이벤트를 주기적으로 발행한다.
 * 결제·취소 API는 이 발행을 기다리지 않는다.
 */
@Component
@ConditionalOnProperty(prefix = "app.outbox", name = "scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisherScheduler {

    private final OutboxPublisherService outboxPublisherService;

    public OutboxPublisherScheduler(OutboxPublisherService outboxPublisherService) {
        this.outboxPublisherService = outboxPublisherService;
    }

    @Scheduled(fixedDelay = 2_000)
    public void publishDueEvents() {
        outboxPublisherService.publishDueEvents();
    }
}
