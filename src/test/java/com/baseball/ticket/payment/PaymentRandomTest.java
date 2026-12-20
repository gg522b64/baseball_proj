package com.baseball.ticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PaymentRandomTest {

    @Test
    void defaultZeroRateNeverFailsAndFullRateAlwaysFails() {
        PaymentRandom random = new PaymentRandom();

        assertThat(random.shouldFail(0.0)).isFalse();
        assertThat(random.shouldFail(1.0)).isTrue();
    }
}
