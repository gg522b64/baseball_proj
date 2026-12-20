package com.baseball.ticket.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.kafka")
public class KafkaConsumerProperties {

    private boolean consumerEnabled = true;
    private int isolationRetryLimit = 3;

    public boolean isConsumerEnabled() {
        return consumerEnabled;
    }

    public void setConsumerEnabled(boolean consumerEnabled) {
        this.consumerEnabled = consumerEnabled;
    }

    public int getIsolationRetryLimit() {
        return isolationRetryLimit;
    }

    public void setIsolationRetryLimit(int isolationRetryLimit) {
        this.isolationRetryLimit = isolationRetryLimit;
    }
}
