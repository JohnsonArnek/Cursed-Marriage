package dev.cursedmarriage.protocol;

import dev.cursedmarriage.model.RelationshipType;

import java.util.UUID;

public record ProtocolMessage(
    ProtocolAction action,
    RelationshipType type,
    String id,
    UUID initiatorUuid,
    String initiatorName,
    UUID targetUuid,
    String targetName,
    long createdAt
) {
}
