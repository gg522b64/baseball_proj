package com.baseball.ticket.seat;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * 좌석과 game_seats를 같은 트랜잭션에서 롤백하는지 검증하기 위한 지점이다.
 * 운영 요청에서는 아무 일도 하지 않는다.
 */
@Component
public class SeatBulkRegistrationProbe {

    private final AtomicBoolean failAfterWrites = new AtomicBoolean(false);

    public void failNextRequest() {
        failAfterWrites.set(true);
    }

    public void reset() {
        failAfterWrites.set(false);
    }

    public void afterWrites() {
        if (failAfterWrites.compareAndSet(true, false)) {
            throw new IllegalStateException("Simulated technical failure after seat writes");
        }
    }
}
