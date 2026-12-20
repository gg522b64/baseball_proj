package com.baseball.ticket.outbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.outbox")
public class OutboxPublisherProperties {

    private int batchSize = 50;
    private Duration publishTimeout = Duration.ofSeconds(5);
    private Duration retryBaseDelay = Duration.ofSeconds(1);
    private Duration retryMaxDelay = Duration.ofSeconds(60);
    private String reservationConfirmedTopic = "ticket.reservation-confirmed";
    private String refundRequestedTopic = "ticket.refund-requested";

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public Duration getPublishTimeout() {
        return publishTimeout;
    }

    public void setPublishTimeout(Duration publishTimeout) {
        this.publishTimeout = publishTimeout;
    }

    public Duration getRetryBaseDelay() {
        return retryBaseDelay;
    }

    public void setRetryBaseDelay(Duration retryBaseDelay) {
        this.retryBaseDelay = retryBaseDelay;
    }

    public Duration getRetryMaxDelay() {
        return retryMaxDelay;
    }

    public void setRetryMaxDelay(Duration retryMaxDelay) {
        this.retryMaxDelay = retryMaxDelay;
    }

    public String getReservationConfirmedTopic() {
        return reservationConfirmedTopic;
    }

    public void setReservationConfirmedTopic(String reservationConfirmedTopic) {
        this.reservationConfirmedTopic = reservationConfirmedTopic;
    }

    public String getRefundRequestedTopic() {
        return refundRequestedTopic;
    }

    public void setRefundRequestedTopic(String refundRequestedTopic) {
        this.refundRequestedTopic = refundRequestedTopic;
    }
}
