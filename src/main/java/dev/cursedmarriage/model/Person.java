package dev.cursedmarriage.model;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class Person {
    public UUID uuid;
    public String name;
    public long lastSeenAt;
    public String clientVersion = "";
    public RelationshipTerms relationshipTerms = RelationshipTerms.UNSPECIFIED;
    public Map<String, String> customRelationshipTerms = new HashMap<>();

    public Person() {
    }

    public Person(UUID uuid, String name, long lastSeenAt) {
        this.uuid = uuid;
        this.name = name;
        this.lastSeenAt = lastSeenAt;
    }
}
