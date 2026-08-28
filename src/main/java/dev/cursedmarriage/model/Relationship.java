package dev.cursedmarriage.model;

import java.util.UUID;

public final class Relationship {
    public String id;
    public RelationshipType type;
    public UUID fromUuid;
    public UUID toUuid;
    public long createdAt;
    public boolean serverManaged;

    public Relationship() {
    }

    public Relationship(String id, RelationshipType type, UUID fromUuid, UUID toUuid, long createdAt) {
        this.id = id;
        this.type = type;
        this.fromUuid = fromUuid;
        this.toUuid = toUuid;
        this.createdAt = createdAt;
        this.serverManaged = false;
    }
}
