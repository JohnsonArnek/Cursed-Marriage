package dev.cursedmarriage.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class FamilyGraph {
    public static final long PROPOSAL_TTL_MILLIS = Duration.ofDays(7).toMillis();
    public static final List<String> RELATIONSHIP_TERM_KEYS = List.of(
        "spouse", "parent", "child", "sibling", "grandparent", "grandchild",
        "aunt_uncle", "niece_nephew", "cousin"
    );

    private final FamilyData data;

    public FamilyGraph(FamilyData data) {
        this.data = Objects.requireNonNull(data, "data");
        if (data.people == null) data.people = new ArrayList<>();
        if (data.relationships == null) data.relationships = new ArrayList<>();
        if (data.pendingProposals == null) data.pendingProposals = new ArrayList<>();
        if (data.customLabels == null) data.customLabels = new HashMap<>();
        if (data.blockedPlayers == null) data.blockedPlayers = new HashSet<>();
    }

    public FamilyData data() {
        return data;
    }

    public void recordPerson(UUID uuid, String name, long now) {
        if (uuid == null || name == null || name.isBlank()) return;
        Optional<Person> existing = data.people.stream().filter(person -> uuid.equals(person.uuid)).findFirst();
        if (existing.isPresent()) {
            existing.get().name = name;
            existing.get().lastSeenAt = now;
        } else {
            data.people.add(new Person(uuid, name, now));
        }
    }

    public Optional<Person> person(UUID uuid) {
        return data.people.stream().filter(person -> uuid.equals(person.uuid)).findFirst();
    }

    public Optional<Person> person(String name) {
        return data.people.stream()
            .filter(person -> person.name != null && person.name.equalsIgnoreCase(name))
            .findFirst();
    }

    public String displayName(UUID uuid) {
        return person(uuid).map(person -> person.name).orElseGet(() -> shortUuid(uuid));
    }

    public String displayRole(Relative relative) {
        String customLabel = data.customLabels.get(relative.uuid().toString());
        if (customLabel != null && !customLabel.isBlank()) return customLabel;
        Person person = person(relative.uuid()).orElse(null);
        RelationshipTerms terms = person == null || person.relationshipTerms == null
            ? RelationshipTerms.UNSPECIFIED
            : person.relationshipTerms;
        if (terms == RelationshipTerms.CUSTOM && person.customRelationshipTerms != null) {
            String customTerm = person.customRelationshipTerms.get(roleKey(relative.role()));
            if (customTerm != null && !customTerm.isBlank()) return customTerm;
        }
        return presetRole(relative.role(), terms);
    }

    public RelationshipTerms relationshipTerms(UUID uuid) {
        return person(uuid)
            .map(person -> person.relationshipTerms == null ? RelationshipTerms.UNSPECIFIED : person.relationshipTerms)
            .orElse(RelationshipTerms.UNSPECIFIED);
    }

    public Map<String, String> customRelationshipTerms(UUID uuid) {
        return person(uuid)
            .map(person -> person.customRelationshipTerms == null
                ? Map.<String, String>of()
                : Map.copyOf(person.customRelationshipTerms))
            .orElse(Map.of());
    }

    public void setRelationshipTerms(UUID uuid, RelationshipTerms terms, Map<String, String> customTerms) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(terms, "terms");
        Person person = person(uuid).orElseThrow(() -> new IllegalArgumentException("That player is not stored."));
        Map<String, String> cleaned = cleanCustomTerms(customTerms);
        person.relationshipTerms = terms;
        person.customRelationshipTerms = new HashMap<>(cleaned);
    }

    public void setCustomLabel(UUID uuid, String label) {
        Objects.requireNonNull(uuid, "uuid");
        String cleaned = label == null ? "" : label.trim();
        if (cleaned.isEmpty() || cleaned.equalsIgnoreCase("clear")) {
            data.customLabels.remove(uuid.toString());
            return;
        }
        if (cleaned.length() > 32) throw new IllegalArgumentException("Custom labels can be at most 32 characters.");
        data.customLabels.put(uuid.toString(), cleaned);
    }

    public boolean block(UUID uuid) {
        return uuid != null && !uuid.equals(data.ownerUuid) && data.blockedPlayers.add(uuid);
    }

    public boolean unblock(UUID uuid) {
        return uuid != null && data.blockedPlayers.remove(uuid);
    }

    public boolean isBlocked(UUID uuid) {
        return uuid != null && data.blockedPlayers.contains(uuid);
    }

    public boolean wouldCreateAdoptionCycle(UUID parent, UUID child) {
        if (parent == null || child == null) return false;
        if (parent.equals(child)) return true;
        Map<UUID, Set<UUID>> childrenByParent = new HashMap<>();
        for (Relationship relationship : data.relationships) {
            if (relationship.type == RelationshipType.ADOPTION) {
                childrenByParent.computeIfAbsent(relationship.fromUuid, ignored -> new HashSet<>())
                    .add(relationship.toUuid);
            }
        }
        ArrayDeque<UUID> queue = new ArrayDeque<>();
        Set<UUID> visited = new HashSet<>();
        queue.add(child);
        while (!queue.isEmpty()) {
            UUID current = queue.removeFirst();
            if (!visited.add(current)) continue;
            if (current.equals(parent)) return true;
            queue.addAll(childrenByParent.getOrDefault(current, Set.of()));
        }
        return false;
    }

    public void reset() {
        data.relationships.clear();
        data.pendingProposals.clear();
        data.customLabels.clear();
        data.blockedPlayers.clear();
        data.people.removeIf(person -> person == null || !Objects.equals(person.uuid, data.ownerUuid));
        person(data.ownerUuid).ifPresent(person -> {
            person.relationshipTerms = RelationshipTerms.UNSPECIFIED;
            person.customRelationshipTerms = new HashMap<>();
        });
    }

    public boolean addPending(Proposal proposal) {
        validateProposal(proposal);
        boolean duplicate = data.pendingProposals.stream().anyMatch(existing -> existing.id.equals(proposal.id));
        if (duplicate) return false;
        data.pendingProposals.add(proposal);
        recordPerson(proposal.initiatorUuid, proposal.initiatorName, proposal.createdAt);
        recordPerson(proposal.targetUuid, proposal.targetName, proposal.createdAt);
        return true;
    }

    public Optional<Proposal> incoming(String id) {
        List<Proposal> incoming = incomingPending();
        if (id == null || id.isBlank()) {
            return incoming.size() == 1 ? Optional.of(incoming.getFirst()) : Optional.empty();
        }

        String query = id.toLowerCase(Locale.ROOT);
        List<Proposal> matches = incoming.stream()
            .filter(proposal -> proposal.initiatorName.equalsIgnoreCase(id)
                || query.length() >= 4 && proposal.id.toLowerCase(Locale.ROOT).startsWith(query))
            .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    public Optional<Proposal> outgoing(String id) {
        return pending(id, ProposalDirection.OUTGOING);
    }

    public List<Proposal> pending() {
        return data.pendingProposals.stream()
            .sorted(Comparator.comparingLong(proposal -> -proposal.createdAt))
            .toList();
    }

    public List<Proposal> incomingPending() {
        return pending().stream()
            .filter(proposal -> proposal.direction == ProposalDirection.INCOMING)
            .toList();
    }

    public boolean removePending(String id) {
        return data.pendingProposals.removeIf(proposal -> proposal.id.equals(id));
    }

    public boolean accept(Proposal proposal) {
        validateProposal(proposal);
        Relationship relationship = new Relationship(
            proposal.id,
            proposal.type,
            proposal.initiatorUuid,
            proposal.targetUuid,
            proposal.createdAt
        );
        boolean added = addRelationship(relationship);
        removePending(proposal.id);
        return added;
    }

    public boolean addRelationship(Relationship relationship) {
        if (relationship == null || relationship.id == null || relationship.type == null
            || relationship.fromUuid == null || relationship.toUuid == null) {
            throw new IllegalArgumentException("Relationship is incomplete");
        }
        if (relationship.fromUuid.equals(relationship.toUuid)) {
            throw new IllegalArgumentException("A player cannot be related to themselves");
        }

        boolean duplicate = data.relationships.stream().anyMatch(existing -> sameEdge(existing, relationship));
        if (duplicate) return false;
        data.relationships.add(relationship);
        return true;
    }

    public Optional<Relationship> relationshipBetween(UUID first, UUID second, RelationshipType type) {
        return data.relationships.stream()
            .filter(relationship -> relationship.type == type && connects(relationship, first, second))
            .findFirst();
    }

    public boolean removeRelationship(String id, UUID first, UUID second, RelationshipType type) {
        return data.relationships.removeIf(relationship -> relationship.id.equalsIgnoreCase(id)
            && relationship.type == type
            && connects(relationship, first, second));
    }

    public List<Relative> relatives(UUID root) {
        Map<String, Relative> result = new HashMap<>();
        Map<UUID, Set<UUID>> parentsByChild = new HashMap<>();
        Map<UUID, Set<UUID>> childrenByParent = new HashMap<>();

        for (Relationship relationship : data.relationships) {
            if (relationship.type == RelationshipType.MARRIAGE) {
                if (root.equals(relationship.fromUuid)) {
                    addRole(result, root, relationship.toUuid, "Spouse", relationship.type);
                } else if (root.equals(relationship.toUuid)) {
                    addRole(result, root, relationship.fromUuid, "Spouse", relationship.type);
                }
            } else if (relationship.type == RelationshipType.ADOPTION) {
                childrenByParent.computeIfAbsent(relationship.fromUuid, ignored -> new HashSet<>())
                    .add(relationship.toUuid);
                parentsByChild.computeIfAbsent(relationship.toUuid, ignored -> new HashSet<>())
                    .add(relationship.fromUuid);
                if (root.equals(relationship.fromUuid)) {
                    addRole(result, root, relationship.toUuid, "Child", relationship.type);
                } else if (root.equals(relationship.toUuid)) {
                    addRole(result, root, relationship.fromUuid, "Parent", relationship.type);
                }
            }
        }

        Set<UUID> parents = related(root, parentsByChild);
        Set<UUID> children = related(root, childrenByParent);
        Set<UUID> siblings = siblingsOf(root, parentsByChild, childrenByParent);
        Set<UUID> grandparents = expand(parents, parentsByChild);
        Set<UUID> grandchildren = expand(children, childrenByParent);
        Set<UUID> auntsAndUncles = new HashSet<>();
        for (UUID parent : parents) {
            auntsAndUncles.addAll(siblingsOf(parent, parentsByChild, childrenByParent));
        }
        Set<UUID> niecesAndNephews = expand(siblings, childrenByParent);
        Set<UUID> cousins = expand(auntsAndUncles, childrenByParent);

        addRoles(result, root, siblings, "Sibling");
        addRoles(result, root, grandparents, "Grandparent");
        addRoles(result, root, grandchildren, "Grandchild");
        addRoles(result, root, auntsAndUncles, "Aunt/Uncle");
        addRoles(result, root, niecesAndNephews, "Niece/Nephew");
        addRoles(result, root, cousins, "Cousin");

        return result.values().stream()
            .sorted(Comparator.comparingInt((Relative relative) -> roleRank(relative.role()))
                .thenComparing(Relative::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    public int pruneExpiredProposals(long now) {
        int before = data.pendingProposals.size();
        data.pendingProposals.removeIf(proposal -> now - proposal.createdAt > PROPOSAL_TTL_MILLIS);
        return before - data.pendingProposals.size();
    }

    public void replaceServerState(FamilyData serverData) {
        Objects.requireNonNull(serverData, "serverData");
        if (!Objects.equals(data.ownerUuid, serverData.ownerUuid)) {
            throw new IllegalArgumentException("Server state belongs to a different player");
        }

        data.relationships.removeIf(relationship -> relationship.serverManaged);
        data.pendingProposals.removeIf(proposal -> proposal.serverManaged);

        if (serverData.people != null) {
            for (Person person : serverData.people) {
                if (person != null) {
                    recordPerson(person.uuid, person.name, person.lastSeenAt);
                    person(person.uuid).ifPresent(stored -> stored.clientVersion = person.clientVersion == null
                        ? ""
                        : person.clientVersion);
                    person(person.uuid).ifPresent(stored -> {
                        stored.relationshipTerms = person.relationshipTerms == null
                            ? RelationshipTerms.UNSPECIFIED
                            : person.relationshipTerms;
                        stored.customRelationshipTerms = new HashMap<>(cleanCustomTerms(person.customRelationshipTerms));
                    });
                }
            }
        }
        if (serverData.relationships != null) {
            for (Relationship relationship : serverData.relationships) {
                relationship.serverManaged = true;
                data.relationships.removeIf(existing -> sameEdge(existing, relationship));
                addRelationship(relationship);
            }
        }
        if (serverData.pendingProposals != null) {
            for (Proposal proposal : serverData.pendingProposals) {
                proposal.serverManaged = true;
                data.pendingProposals.removeIf(existing -> existing.id.equals(proposal.id));
                addPending(proposal);
            }
        }
        data.serviceVersion = serverData.serviceVersion == null ? "" : serverData.serviceVersion;
        data.minimumClientVersion = serverData.minimumClientVersion == null ? "" : serverData.minimumClientVersion;
        data.graphVisibility = serverData.graphVisibility == null ? "EXTENDED" : serverData.graphVisibility;
    }

    private Optional<Proposal> pending(String id, ProposalDirection direction) {
        String query = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (query.length() < 8) return Optional.empty();
        return data.pendingProposals.stream()
            .filter(proposal -> proposal.id.toLowerCase(Locale.ROOT).startsWith(query)
                && proposal.direction == direction)
            .findFirst();
    }

    private Relative relative(UUID uuid, String role, RelationshipType type) {
        return new Relative(uuid, displayName(uuid), role, type);
    }

    private void addRoles(Map<String, Relative> result, UUID root, Collection<UUID> people, String role) {
        for (UUID person : people) addRole(result, root, person, role, RelationshipType.ADOPTION);
    }

    private void addRole(
        Map<String, Relative> result,
        UUID root,
        UUID person,
        String role,
        RelationshipType type
    ) {
        if (person.equals(root)) return;
        result.putIfAbsent(person + "\u0000" + role, relative(person, role, type));
    }

    private static Set<UUID> related(UUID person, Map<UUID, Set<UUID>> relationships) {
        return new HashSet<>(relationships.getOrDefault(person, Set.of()));
    }

    private static Set<UUID> expand(Collection<UUID> people, Map<UUID, Set<UUID>> relationships) {
        Set<UUID> result = new HashSet<>();
        for (UUID person : people) result.addAll(relationships.getOrDefault(person, Set.of()));
        return result;
    }

    private static Set<UUID> siblingsOf(
        UUID person,
        Map<UUID, Set<UUID>> parentsByChild,
        Map<UUID, Set<UUID>> childrenByParent
    ) {
        Set<UUID> result = expand(parentsByChild.getOrDefault(person, Set.of()), childrenByParent);
        result.remove(person);
        return result;
    }

    private static int roleRank(String role) {
        return switch (role) {
            case "Spouse" -> 0;
            case "Parent" -> 1;
            case "Child" -> 2;
            case "Sibling" -> 3;
            case "Grandparent" -> 4;
            case "Grandchild" -> 5;
            case "Aunt/Uncle" -> 6;
            case "Niece/Nephew" -> 7;
            case "Cousin" -> 8;
            default -> 100;
        };
    }

    public static String roleKey(String role) {
        return switch (role) {
            case "Spouse" -> "spouse";
            case "Parent" -> "parent";
            case "Child" -> "child";
            case "Sibling" -> "sibling";
            case "Grandparent" -> "grandparent";
            case "Grandchild" -> "grandchild";
            case "Aunt/Uncle" -> "aunt_uncle";
            case "Niece/Nephew" -> "niece_nephew";
            case "Cousin" -> "cousin";
            default -> role.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        };
    }

    public static String neutralRole(String key) {
        return switch (key) {
            case "spouse" -> "Spouse";
            case "parent" -> "Parent";
            case "child" -> "Child";
            case "sibling" -> "Sibling";
            case "grandparent" -> "Grandparent";
            case "grandchild" -> "Grandchild";
            case "aunt_uncle" -> "Parent's Sibling";
            case "niece_nephew" -> "Sibling's Child";
            case "cousin" -> "Cousin";
            default -> key;
        };
    }

    private static String presetRole(String role, RelationshipTerms terms) {
        if (terms == RelationshipTerms.MASCULINE) {
            return switch (role) {
                case "Spouse" -> "Husband";
                case "Parent" -> "Father";
                case "Child" -> "Son";
                case "Sibling" -> "Brother";
                case "Grandparent" -> "Grandfather";
                case "Grandchild" -> "Grandson";
                case "Aunt/Uncle" -> "Uncle";
                case "Niece/Nephew" -> "Nephew";
                default -> role;
            };
        }
        if (terms == RelationshipTerms.FEMININE) {
            return switch (role) {
                case "Spouse" -> "Wife";
                case "Parent" -> "Mother";
                case "Child" -> "Daughter";
                case "Sibling" -> "Sister";
                case "Grandparent" -> "Grandmother";
                case "Grandchild" -> "Granddaughter";
                case "Aunt/Uncle" -> "Aunt";
                case "Niece/Nephew" -> "Niece";
                default -> role;
            };
        }
        return neutralRole(roleKey(role));
    }

    private static Map<String, String> cleanCustomTerms(Map<String, String> customTerms) {
        Map<String, String> cleaned = new HashMap<>();
        if (customTerms == null) return cleaned;
        for (Map.Entry<String, String> entry : customTerms.entrySet()) {
            if (!RELATIONSHIP_TERM_KEYS.contains(entry.getKey()) || entry.getValue() == null) continue;
            String value = entry.getValue().trim();
            if (value.isEmpty()) continue;
            if (value.length() > 24) {
                throw new IllegalArgumentException("Custom relationship terms can be at most 24 characters.");
            }
            cleaned.put(entry.getKey(), value);
        }
        return cleaned;
    }

    private static boolean sameEdge(Relationship first, Relationship second) {
        if (first.id.equals(second.id)) return true;
        if (first.type != second.type) return false;
        if (first.type == RelationshipType.MARRIAGE) {
            return first.fromUuid.equals(second.fromUuid) && first.toUuid.equals(second.toUuid)
                || first.fromUuid.equals(second.toUuid) && first.toUuid.equals(second.fromUuid);
        }
        return first.fromUuid.equals(second.fromUuid) && first.toUuid.equals(second.toUuid);
    }

    private static boolean connects(Relationship relationship, UUID first, UUID second) {
        return relationship.fromUuid.equals(first) && relationship.toUuid.equals(second)
            || relationship.fromUuid.equals(second) && relationship.toUuid.equals(first);
    }

    private static void validateProposal(Proposal proposal) {
        if (proposal == null || proposal.id == null || proposal.type == null
            || proposal.initiatorUuid == null || proposal.targetUuid == null
            || proposal.initiatorName == null || proposal.targetName == null
            || proposal.direction == null) {
            throw new IllegalArgumentException("Proposal is incomplete");
        }
        if (proposal.initiatorUuid.equals(proposal.targetUuid)) {
            throw new IllegalArgumentException("A player cannot propose to themselves");
        }
    }

    private static String shortUuid(UUID uuid) {
        return uuid.toString().substring(0, 8).toLowerCase(Locale.ROOT);
    }
}
