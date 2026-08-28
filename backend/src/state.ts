import type { Env, PlayerRow, ProposalRow, RelationshipRow, SessionPlayer } from "./types";
import { parseStoredCustomTerms } from "./privacy";
import { hyphenateUuid } from "./util";

export async function getState(env: Env, player: SessionPlayer): Promise<unknown> {
  const [relationshipsResult, proposalsResult, preferences] = await Promise.all([
    env.DB.prepare(
      `WITH RECURSIVE family_nodes(uuid, depth) AS (
         VALUES (?, 0)
         UNION
         SELECT CASE
                  WHEN relationship.from_uuid = family_node.uuid THEN relationship.to_uuid
                  ELSE relationship.from_uuid
                END,
                family_node.depth + 1
           FROM family_nodes AS family_node
           JOIN relationships AS relationship
            ON relationship.ended_at IS NULL
            AND (relationship.from_uuid = family_node.uuid OR relationship.to_uuid = family_node.uuid)
           JOIN players AS candidate
             ON candidate.uuid = CASE
                  WHEN relationship.from_uuid = family_node.uuid THEN relationship.to_uuid
                  ELSE relationship.from_uuid
                END
           JOIN players AS current_player ON current_player.uuid = family_node.uuid
          WHERE family_node.depth < 4
            AND (family_node.depth = 0 OR (
              current_player.graph_visibility = 'EXTENDED'
              AND candidate.graph_visibility = 'EXTENDED'
            ))
            AND NOT EXISTS (
              SELECT 1 FROM player_blocks AS block
               WHERE (block.blocker_uuid = ? AND block.blocked_uuid = candidate.uuid)
                  OR (block.blocker_uuid = candidate.uuid AND block.blocked_uuid = ?)
            )
       )
       SELECT DISTINCT relationship.*
         FROM relationships AS relationship
         JOIN family_nodes AS from_node ON from_node.uuid = relationship.from_uuid
         JOIN family_nodes AS to_node ON to_node.uuid = relationship.to_uuid
        WHERE relationship.ended_at IS NULL
        ORDER BY relationship.created_at`
    ).bind(player.uuid, player.uuid, player.uuid).all<RelationshipRow>(),
    env.DB.prepare(
      `SELECT * FROM proposals
        WHERE status = 'PENDING' AND (initiator_uuid = ? OR target_uuid = ?)
        ORDER BY created_at DESC`
    ).bind(player.uuid, player.uuid).all<ProposalRow>(),
    env.DB.prepare("SELECT graph_visibility FROM players WHERE uuid = ?")
      .bind(player.uuid).first<{ graph_visibility: "DIRECT" | "EXTENDED" }>()
  ]);

  const relationships = relationshipsResult.results;
  const proposals = proposalsResult.results;
  const playerIds = new Set<string>([player.uuid]);
  for (const relationship of relationships) {
    playerIds.add(relationship.from_uuid);
    playerIds.add(relationship.to_uuid);
  }
  for (const proposal of proposals) {
    playerIds.add(proposal.initiator_uuid);
    playerIds.add(proposal.target_uuid);
  }

  const ids = [...playerIds];
  const placeholders = ids.map(() => "?").join(", ");
  const peopleResult = await env.DB.prepare(
    `SELECT * FROM players WHERE uuid IN (${placeholders}) ORDER BY lower(name)`
  ).bind(...ids).all<PlayerRow>();
  const names = new Map(peopleResult.results.map(person => [person.uuid, person.name]));

  return {
    schemaVersion: 1,
    serviceVersion: "0.6.0",
    minimumClientVersion: "0.3.2",
    graphVisibility: preferences?.graph_visibility ?? "EXTENDED",
    ownerUuid: hyphenateUuid(player.uuid),
    ownerName: player.name,
    people: peopleResult.results.map(person => ({
      uuid: hyphenateUuid(person.uuid),
      name: person.name,
      lastSeenAt: person.last_seen_at,
      clientVersion: person.client_version,
      relationshipTerms: person.relationship_terms,
      customRelationshipTerms: parseStoredCustomTerms(person.custom_relationship_terms)
    })),
    relationships: relationships.map(relationship => ({
      id: relationship.id,
      type: relationship.type,
      fromUuid: hyphenateUuid(relationship.from_uuid),
      toUuid: hyphenateUuid(relationship.to_uuid),
      createdAt: relationship.created_at,
      serverManaged: true
    })),
    pendingProposals: proposals.map(proposal => ({
      id: proposal.id,
      type: proposal.type,
      initiatorUuid: hyphenateUuid(proposal.initiator_uuid),
      initiatorName: names.get(proposal.initiator_uuid) ?? proposal.initiator_uuid,
      targetUuid: hyphenateUuid(proposal.target_uuid),
      targetName: names.get(proposal.target_uuid) ?? proposal.target_uuid,
      createdAt: proposal.created_at,
      direction: proposal.target_uuid === player.uuid ? "INCOMING" : "OUTGOING",
      serverManaged: true
    }))
  };
}
