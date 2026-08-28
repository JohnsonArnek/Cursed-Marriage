package dev.cursedmarriage.model;

import java.util.UUID;

public final class Proposal {
    public String id;
    public RelationshipType type;
    public UUID initiatorUuid;
    public String initiatorName;
    public UUID targetUuid;
    public String targetName;
    public long createdAt;
    public ProposalDirection direction;
    public boolean serverManaged;

    public Proposal() {
    }

    public Proposal(
        String id,
        RelationshipType type,
        UUID initiatorUuid,
        String initiatorName,
        UUID targetUuid,
        String targetName,
        long createdAt,
        ProposalDirection direction
    ) {
        this.id = id;
        this.type = type;
        this.initiatorUuid = initiatorUuid;
        this.initiatorName = initiatorName;
        this.targetUuid = targetUuid;
        this.targetName = targetName;
        this.createdAt = createdAt;
        this.direction = direction;
        this.serverManaged = false;
    }
}
