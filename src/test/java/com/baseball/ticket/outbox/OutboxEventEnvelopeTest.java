package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class OutboxEventEnvelopeTest {

    @Test
    void wrapsBusinessPayloadWithoutCardOrAuthFields() {
        UUID eventId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        OutboxEvent event = new OutboxEvent(
                eventId,
                "RESERVATION_CONFIRMED",
                "RESERVATION",
                42L,
                "{\"reservationId\":42,\"userId\":7,\"paymentId\":9,\"amount\":12000}",
                Instant.parse("2026-12-20T12:00:00Z")
        );
        OutboxPublisherProperties properties = new OutboxPublisherProperties();

        String json = OutboxEventEnvelope.toJson(event);

        assertThat(OutboxEventEnvelope.topicOf(event, properties)).isEqualTo("ticket.reservation-confirmed");
        assertThat(json).contains("\"eventId\":\"" + eventId + "\"");
        assertThat(json).contains("\"eventType\":\"RESERVATION_CONFIRMED\"");
        assertThat(json).contains("\"eventVersion\":1");
        assertThat(json).contains("\"aggregateId\":42");
        assertThat(json).contains("\"reservationId\":42");
        assertThat(json).doesNotContain("cardNumber");
        assertThat(json).doesNotContain("accessToken");
        assertThat(json).doesNotContain("password");
    }

    @Test
    void compactifiesJsonbPayloadSpacing() {
        OutboxEvent event = new OutboxEvent(
                UUID.fromString("11111111-1111-1111-1111-111111111111"),
                "REFUND_REQUESTED",
                "RESERVATION",
                42L,
                "{\"reservationId\": 42, \"refundStatus\": \"REQUESTED\"}",
                Instant.parse("2026-12-20T12:00:00Z")
        );

        String json = OutboxEventEnvelope.toJson(event);

        assertThat(json).contains("\"reservationId\":42");
        assertThat(json).contains("\"refundStatus\":\"REQUESTED\"");
        assertThat(json).doesNotContain("\"reservationId\": 42");
    }
}
