package com.billpay.shared;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every event on Kafka has the same envelope (API Specification: events): event_id, occurred_at,
 * type, version, aggregate_id and payload.
 */
public record EventEnvelope(UUID eventId, Instant occurredAt, String type, int version, UUID aggregateId,
        Map<String, Object> payload) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public String toJson() {
        return JSON.writeValueAsString(Map.of("event_id", eventId.toString(), "occurred_at", occurredAt.toString(),
                "type", type, "version", version, "aggregate_id", aggregateId.toString(), "payload", payload));
    }

    public static EventEnvelope fromJson(String json) {
        JsonNode node = JSON.readTree(json);
        return new EventEnvelope(UUID.fromString(node.get("event_id").asString()),
                Instant.parse(node.get("occurred_at").asString()), node.get("type").asString(),
                node.get("version").asInt(), UUID.fromString(node.get("aggregate_id").asString()),
                JSON.convertValue(node.get("payload"), new TypeReference<Map<String, Object>>() { }));
    }

    public String payloadString(String field) {
        Object value = payload.get(field);
        return value == null ? null : value.toString();
    }
}
