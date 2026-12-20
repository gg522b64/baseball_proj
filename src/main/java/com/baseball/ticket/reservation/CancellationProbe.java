package com.baseball.ticket.reservation;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * 취소·좌석·환불·Outbox·멱등 키가 같은 트랜잭션에서 롤백되는지 검증하기 위한 지점이다.
 * 운영 요청에서는 아무 일도 하지 않는다.
 */
@Component
public class CancellationProbe {

    private final AtomicBoolean failAfterWrites = new AtomicBoolean(false);

    public void failNextRequest() {
        failAfterWrites.set(true);
    }

    public void reset() {
        failAfterWrites.set(false);
    }

    public void afterWrites() {
        if (failAfterWrites.compareAndSet(true, false)) {
            throw new IllegalStateException("Simulated technical failure after cancellation writes");
        }
    }
}
