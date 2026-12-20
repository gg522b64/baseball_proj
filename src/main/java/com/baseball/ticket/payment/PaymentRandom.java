package com.baseball.ticket.payment;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

/**
 * 확률 실패 판정. 테스트에서만 다음 실패를 강제할 수 있다.
 */
@Component
public class PaymentRandom {

    private final AtomicInteger forcedFailures = new AtomicInteger(0);

    public void failNext(int count) {
        forcedFailures.set(count);
    }

    public void reset() {
        forcedFailures.set(0);
    }

    public boolean shouldFail(double failureRate) {
        if (forcedFailures.get() > 0) {
            forcedFailures.decrementAndGet();
            return true;
        }
        if (failureRate <= 0.0) {
            return false;
        }
        if (failureRate >= 1.0) {
            return true;
        }
        return ThreadLocalRandom.current().nextDouble() < failureRate;
    }
}
