package dev.cursedmarriage.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class FamilyData {
    public int schemaVersion = 1;
    public UUID ownerUuid;
    public String ownerName;
    public List<Person> people = new ArrayList<>();
    public List<Relationship> relationships = new ArrayList<>();
    public List<Proposal> pendingProposals = new ArrayList<>();
    public Map<String, String> customLabels = new HashMap<>();
    public Set<UUID> blockedPlayers = new HashSet<>();
    public String serviceVersion = "";
    public String minimumClientVersion = "";
    public String graphVisibility = "EXTENDED";

    public FamilyData() {
    }

    public FamilyData(UUID ownerUuid, String ownerName) {
        this.ownerUuid = ownerUuid;
        this.ownerName = ownerName;
    }
}
