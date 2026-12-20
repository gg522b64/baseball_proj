package com.baseball.ticket.outbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Kafka로 보내는 이벤트 봉투. Outbox 행의 업무 payload를 그대로 넣고,
 * 카드번호·인증 정보는 포함하지 않는다.
 */
public final class OutboxEventEnvelope {

    public static final int CURRENT_VERSION = 1;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private OutboxEventEnvelope() {
    }

    public static String topicOf(OutboxEvent event, OutboxPublisherProperties properties) {
        return switch (event.getEventType()) {
            case "RESERVATION_CONFIRMED" -> properties.getReservationConfirmedTopic();
            case "REFUND_REQUESTED" -> properties.getRefundRequestedTopic();
            default -> throw new IllegalArgumentException("Unsupported outbox event type: " + event.getEventType());
        };
    }

    public static String toJson(OutboxEvent event) {
        ObjectNode envelope = OBJECT_MAPPER.createObjectNode();
        envelope.put("eventId", event.getId().toString());
        envelope.put("eventType", event.getEventType());
        envelope.put("eventVersion", CURRENT_VERSION);
        envelope.put("occurredAt", event.getCreatedAt().toString());
        envelope.put("aggregateType", event.getAggregateType());
        envelope.put("aggregateId", event.getAggregateId());
        envelope.set("payload", payloadNode(event.getPayload()));
        return OBJECT_MAPPER.writeValueAsString(envelope);
    }

    private static JsonNode payloadNode(String payload) {
        try {
            return OBJECT_MAPPER.readTree(payload);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Outbox payload is not valid JSON", ex);
        }
    }
}
