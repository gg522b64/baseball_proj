package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KafkaEventEnvelopeTest {

    @Test
    void parsesSupportedEnvelope() {
        KafkaEventEnvelope envelope = KafkaEventEnvelope.parse("""
                {"eventId":"11111111-1111-1111-1111-111111111111","eventType":"RESERVATION_CONFIRMED","eventVersion":1,"aggregateType":"RESERVATION","aggregateId":42,"payload":{"reservationId":42,"userId":7}}
                """);

        envelope.requireSupported("RESERVATION_CONFIRMED");
        assertThat(envelope.eventId()).hasToString("11111111-1111-1111-1111-111111111111");
        assertThat(envelope.requiredLong("reservationId")).isEqualTo(42L);
        assertThat(envelope.requiredLong("userId")).isEqualTo(7L);
    }

    @Test
    void rejectsUnsupportedVersion() {
        KafkaEventEnvelope envelope = KafkaEventEnvelope.parse("""
                {"eventId":"11111111-1111-1111-1111-111111111111","eventType":"RESERVATION_CONFIRMED","eventVersion":2,"aggregateType":"RESERVATION","aggregateId":42,"payload":{"reservationId":42}}
                """);

        assertThatThrownBy(() -> envelope.requireSupported("RESERVATION_CONFIRMED"))
                .isInstanceOf(KafkaEventProcessingException.class)
                .hasMessageContaining("Unsupported event version");
    }
}
