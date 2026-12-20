package com.baseball.ticket.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.payment")
public class PaymentProperties {

    /**
     * Mock 결제 확률 실패율. 기본 0.0. 카드 만료 고정 실패와 별개다.
     */
    private double failureRate = 0.0;

    public double getFailureRate() {
        return failureRate;
    }

    public void setFailureRate(double failureRate) {
        if (failureRate < 0.0 || failureRate > 1.0) {
            throw new IllegalArgumentException("app.payment.failure-rate must be between 0.0 and 1.0");
        }
        this.failureRate = failureRate;
    }
}
