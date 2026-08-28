package dev.cursedmarriage.model;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FamilyGraphTest {
    private static final UUID ALICE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID GRANDPARENT = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID SIBLING = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID AUNT = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID COUSIN = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID NEPHEW = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID CHILD = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID GRANDCHILD = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private FamilyGraph graph;

    @BeforeEach
    void setUp() {
        graph = new FamilyGraph(new FamilyData(ALICE, "Alice"));
        graph.recordPerson(ALICE, "Alice", 1L);
        graph.recordPerson(BOB, "Bob", 1L);
    }

    @Test
    void marriageIsSymmetricAndIdempotent() {
        Relationship edge = new Relationship("edge-1", RelationshipType.MARRIAGE, ALICE, BOB, 2L);
        assertTrue(graph.addRelationship(edge));
        assertFalse(graph.addRelationship(new Relationship("edge-2", RelationshipType.MARRIAGE, BOB, ALICE, 3L)));

        assertEquals("Spouse", graph.relatives(ALICE).getFirst().role());
        assertEquals("Spouse", graph.relatives(BOB).getFirst().role());
    }

    @Test
    void adoptionPreservesParentChildDirection() {
        graph.addRelationship(new Relationship("edge-1", RelationshipType.ADOPTION, ALICE, BOB, 2L));

        assertEquals("Child", graph.relatives(ALICE).getFirst().role());
        assertEquals("Parent", graph.relatives(BOB).getFirst().role());
    }

    @Test
    void eitherParticipantCanRemoveAConnectedRelationship() {
        Relationship edge = new Relationship(
            "0123456789abcdef0123456789abcdef",
            RelationshipType.ADOPTION,
            ALICE,
            BOB,
            2L
        );
        graph.addRelationship(edge);

        assertTrue(graph.removeRelationship(edge.id, BOB, ALICE, RelationshipType.ADOPTION));
        assertTrue(graph.relatives(ALICE).isEmpty());
        assertTrue(graph.relatives(BOB).isEmpty());
    }

    @Test
    void acceptingProposalAddsEdgeAndClearsPending() {
        Proposal proposal = new Proposal(
            "0123456789abcdef0123456789abcdef",
            RelationshipType.MARRIAGE,
            ALICE,
            "Alice",
            BOB,
            "Bob",
            2L,
            ProposalDirection.INCOMING
        );
        graph.addPending(proposal);

        assertTrue(graph.incoming("01234567").isPresent());
        assertTrue(graph.incoming(null).isPresent());
        assertTrue(graph.incoming("Alice").isPresent());
        assertTrue(graph.accept(proposal));
        assertTrue(graph.pending().isEmpty());
        assertEquals(1, graph.relatives(ALICE).size());
    }

    @Test
    void serverSyncReplacesOnlyServerManagedRecords() {
        Relationship legacy = new Relationship("legacy", RelationshipType.ADOPTION, ALICE, BOB, 2L);
        graph.addRelationship(legacy);

        FamilyData firstState = new FamilyData(ALICE, "Alice");
        Relationship serverMarriage = new Relationship(
            "0123456789abcdef0123456789abcdef",
            RelationshipType.MARRIAGE,
            ALICE,
            BOB,
            3L
        );
        serverMarriage.serverManaged = true;
        firstState.relationships.add(serverMarriage);
        graph.replaceServerState(firstState);

        assertEquals(2, graph.data().relationships.size());
        assertEquals(2, graph.relatives(ALICE).size());

        graph.replaceServerState(new FamilyData(ALICE, "Alice"));
        assertEquals(1, graph.data().relationships.size());
        assertEquals("Child", graph.relatives(ALICE).getFirst().role());
    }

    @Test
    void infersExtendedFamilyFromDirectedParentChildEdges() {
        record(GRANDPARENT, "Grandparent");
        record(SIBLING, "Sibling");
        record(AUNT, "Aunt");
        record(COUSIN, "Cousin");
        record(NEPHEW, "Nephew");
        record(CHILD, "Child");
        record(GRANDCHILD, "Grandchild");

        adopt(GRANDPARENT, BOB, "grand-parent");
        adopt(BOB, ALICE, "parent-alice");
        adopt(BOB, SIBLING, "parent-sibling");
        adopt(GRANDPARENT, AUNT, "grand-aunt");
        adopt(AUNT, COUSIN, "aunt-cousin");
        adopt(SIBLING, NEPHEW, "sibling-nephew");
        adopt(ALICE, CHILD, "alice-child");
        adopt(CHILD, GRANDCHILD, "child-grandchild");

        Map<UUID, String> roles = graph.relatives(ALICE).stream()
            .collect(Collectors.toMap(Relative::uuid, Relative::role));
        assertEquals("Parent", roles.get(BOB));
        assertEquals("Sibling", roles.get(SIBLING));
        assertEquals("Grandparent", roles.get(GRANDPARENT));
        assertEquals("Aunt/Uncle", roles.get(AUNT));
        assertEquals("Cousin", roles.get(COUSIN));
        assertEquals("Niece/Nephew", roles.get(NEPHEW));
        assertEquals("Child", roles.get(CHILD));
        assertEquals("Grandchild", roles.get(GRANDCHILD));
    }

    @Test
    void customLabelsBlocksCycleWarningsAndResetRemainLocalAndSafe() {
        adopt(BOB, ALICE, "bob-alice");
        assertTrue(graph.wouldCreateAdoptionCycle(ALICE, BOB));
        assertFalse(graph.wouldCreateAdoptionCycle(ALICE, CHILD));

        Relative parent = graph.relatives(ALICE).getFirst();
        graph.setRelationshipTerms(BOB, RelationshipTerms.FEMININE, Map.of());
        assertEquals("Mother", graph.displayRole(parent));
        graph.setRelationshipTerms(BOB, RelationshipTerms.CUSTOM, Map.of("parent", "Mama"));
        assertEquals("Mama", graph.displayRole(parent));
        graph.setCustomLabel(BOB, "Grandpa Bob");
        assertEquals("Grandpa Bob", graph.displayRole(parent));
        graph.setCustomLabel(BOB, "clear");
        assertEquals("Mama", graph.displayRole(parent));
        graph.setRelationshipTerms(BOB, RelationshipTerms.UNSPECIFIED, Map.of());
        assertEquals("Parent", graph.displayRole(parent));

        assertTrue(graph.block(BOB));
        assertTrue(graph.isBlocked(BOB));
        graph.reset();
        assertTrue(graph.relatives(ALICE).isEmpty());
        assertFalse(graph.isBlocked(BOB));
    }

    private void record(UUID uuid, String name) {
        graph.recordPerson(uuid, name, 1L);
    }

    private void adopt(UUID parent, UUID child, String id) {
        graph.addRelationship(new Relationship(id, RelationshipType.ADOPTION, parent, child, 2L));
    }
}
