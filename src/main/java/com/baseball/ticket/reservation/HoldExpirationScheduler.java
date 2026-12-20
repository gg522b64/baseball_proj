package com.baseball.ticket.reservation;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Lazy 만료의 보조 정리. 정합성의 최종 기준은 요청 트랜잭션과 PostgreSQL이다.
 */
@Component
public class HoldExpirationScheduler {

    private final HoldExpirationService holdExpirationService;

    public HoldExpirationScheduler(HoldExpirationService holdExpirationService) {
        this.holdExpirationService = holdExpirationService;
    }

    @Scheduled(fixedDelay = 30_000)
    public void expireDueHolds() {
        holdExpirationService.expireDueHolds();
    }
}
