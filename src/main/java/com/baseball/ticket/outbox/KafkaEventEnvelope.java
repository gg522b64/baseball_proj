package com.baseball.ticket.outbox;

import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Publisher가 보낸 Kafka 이벤트 봉투를 검증하고 읽는다.
 */
public record KafkaEventEnvelope(
        UUID eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        long aggregateId,
        JsonNode payload
) {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public static KafkaEventEnvelope parse(String json) {
        if (json == null || json.isBlank()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Kafka event body is empty"
            );
        }
        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(json);
        } catch (RuntimeException ex) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Kafka event is not valid JSON",
                    ex
            );
        }
        if (root == null || !root.isObject()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Kafka event envelope must be a JSON object"
            );
        }
        UUID eventId = readUuid(root, "eventId");
        String eventType = readText(root, "eventType");
        int eventVersion = readInt(root, "eventVersion");
        String aggregateType = readText(root, "aggregateType");
        long aggregateId = readLong(root, "aggregateId");
        JsonNode payload = root.get("payload");
        if (payload == null || !payload.isObject()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_PAYLOAD,
                    "Kafka event payload must be a JSON object"
            );
        }
        return new KafkaEventEnvelope(eventId, eventType, eventVersion, aggregateType, aggregateId, payload);
    }

    public static UUID tryExtractEventId(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                return null;
            }
            JsonNode value = root.get("eventId");
            if (value == null || !value.isTextual() || value.textValue().isBlank()) {
                return null;
            }
            return UUID.fromString(value.textValue());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    public void requireSupported(String expectedType) {
        if (!expectedType.equals(eventType)) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.UNSUPPORTED_EVENT_TYPE,
                    "Unsupported event type: " + eventType
            );
        }
        if (eventVersion != OutboxEventEnvelope.CURRENT_VERSION) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.UNSUPPORTED_EVENT_VERSION,
                    "Unsupported event version: " + eventVersion
            );
        }
        if (!"RESERVATION".equals(aggregateType)) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.UNSUPPORTED_AGGREGATE_TYPE,
                    "Unsupported aggregate type: " + aggregateType
            );
        }
    }

    public long requiredLong(String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isNumber()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_PAYLOAD,
                    "Missing numeric payload field: " + field
            );
        }
        return value.longValue();
    }

    public int requiredInt(String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isNumber()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_PAYLOAD,
                    "Missing numeric payload field: " + field
            );
        }
        return value.intValue();
    }

    private static UUID readUuid(JsonNode root, String field) {
        String value = readText(root, field);
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Invalid UUID field: " + field,
                    ex
            );
        }
    }

    private static String readText(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Missing text field: " + field
            );
        }
        return value.textValue();
    }

    private static int readInt(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || !value.isNumber()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Missing numeric field: " + field
            );
        }
        return value.intValue();
    }

    private static long readLong(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || !value.isNumber()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_ENVELOPE,
                    "Missing numeric field: " + field
            );
        }
        return value.longValue();
    }
}
