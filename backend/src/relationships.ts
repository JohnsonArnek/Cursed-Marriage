import type { Env, ProposalRow, RelationshipRow, RelationshipType, SessionPlayer } from "./types";
import {
  ApiError,
  hyphenateUuid,
  normalizeUuid,
  pairKey,
  randomHex,
  validateType
} from "./util";

export async function createProposal(
  env: Env,
  actor: SessionPlayer,
  targetUuidValue: unknown,
  typeValue: unknown
): Promise<unknown> {
  const targetUuid = normalizeUuid(targetUuidValue);
  const type = validateType(typeValue);
  if (targetUuid === actor.uuid) throw new ApiError(409, "self_relationship", "You cannot propose to yourself.");

  const target = await env.DB.prepare("SELECT name FROM players WHERE uuid = ?")
    .bind(targetUuid).first<{ name: string }>();
  if (!target) {
    throw new ApiError(404, "player_not_registered", "That player has not connected to this family service yet.");
  }

  const blocked = await env.DB.prepare(
    `SELECT 1 AS blocked FROM player_blocks
      WHERE (blocker_uuid = ? AND blocked_uuid = ?)
         OR (blocker_uuid = ? AND blocked_uuid = ?)
      LIMIT 1`
  ).bind(actor.uuid, targetUuid, targetUuid, actor.uuid).first<{ blocked: number }>();
  if (blocked) throw new ApiError(403, "player_blocked", "Family proposals are blocked between these players.");

  const key = pairKey(actor.uuid, targetUuid);
  const active = await env.DB.prepare(
    "SELECT id FROM relationships WHERE type = ? AND pair_key = ? AND ended_at IS NULL"
  ).bind(type, key).first<{ id: string }>();
  if (active) throw new ApiError(409, "relationship_exists", "That relationship already exists.");

  const proposal = {
    id: randomHex(16),
    type,
    pairKey: key,
    initiatorUuid: actor.uuid,
    targetUuid,
    createdAt: Date.now()
  };
  try {
    await env.DB.prepare(
      `INSERT INTO proposals
         (id, type, pair_key, initiator_uuid, target_uuid, status, created_at)
       VALUES (?, ?, ?, ?, ?, 'PENDING', ?)`
    ).bind(
      proposal.id,
      proposal.type,
      proposal.pairKey,
      proposal.initiatorUuid,
      proposal.targetUuid,
      proposal.createdAt
    ).run();
  } catch (error) {
    if (String(error).includes("UNIQUE")) {
      throw new ApiError(409, "proposal_exists", "A proposal between these players is already pending.");
    }
    throw error;
  }

  return {
    id: proposal.id,
    type,
    initiatorUuid: hyphenateUuid(actor.uuid),
    initiatorName: actor.name,
    targetUuid: hyphenateUuid(targetUuid),
    targetName: target.name,
    createdAt: proposal.createdAt,
    direction: "OUTGOING",
    serverManaged: true
  };
}

export async function resolveProposal(
  env: Env,
  actor: SessionPlayer,
  proposalId: string,
  accept: boolean
): Promise<unknown> {
  validateId(proposalId);
  const proposal = await env.DB.prepare("SELECT * FROM proposals WHERE id = ?")
    .bind(proposalId).first<ProposalRow>();
  if (!proposal) throw new ApiError(404, "proposal_not_found", "The proposal does not exist.");
  if (proposal.target_uuid !== actor.uuid) throw new ApiError(403, "not_proposal_target", "Only the target can resolve this proposal.");
  if (proposal.status !== "PENDING") throw new ApiError(409, "proposal_resolved", "The proposal was already resolved.");

  const now = Date.now();
  if (!accept) {
    await env.DB.prepare(
      "UPDATE proposals SET status = 'REJECTED', resolved_at = ? WHERE id = ? AND status = 'PENDING'"
    ).bind(now, proposal.id).run();
    return { id: proposal.id, status: "REJECTED", resolvedAt: now };
  }

  try {
    await env.DB.batch([
      env.DB.prepare(
        "UPDATE proposals SET status = 'ACCEPTED', resolved_at = ? WHERE id = ? AND status = 'PENDING'"
      ).bind(now, proposal.id),
      env.DB.prepare(
        `INSERT INTO relationships
           (id, type, pair_key, from_uuid, to_uuid, created_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      ).bind(
        proposal.id,
        proposal.type,
        proposal.pair_key,
        proposal.initiator_uuid,
        proposal.target_uuid,
        now
      ),
      env.DB.prepare(
        "INSERT INTO relationship_events (id, relationship_id, actor_uuid, event_type, created_at) VALUES (?, ?, ?, 'CREATED', ?)"
      ).bind(randomHex(16), proposal.id, actor.uuid, now)
    ]);
  } catch (error) {
    if (String(error).includes("UNIQUE")) {
      throw new ApiError(409, "relationship_exists", "That relationship already exists.");
    }
    throw error;
  }
  return { id: proposal.id, status: "ACCEPTED", resolvedAt: now };
}

export async function endRelationship(env: Env, actor: SessionPlayer, relationshipId: string): Promise<unknown> {
  validateId(relationshipId);
  const relationship = await env.DB.prepare("SELECT * FROM relationships WHERE id = ?")
    .bind(relationshipId).first<RelationshipRow>();
  if (!relationship) throw new ApiError(404, "relationship_not_found", "The relationship does not exist.");
  if (relationship.from_uuid !== actor.uuid && relationship.to_uuid !== actor.uuid) {
    throw new ApiError(403, "not_participant", "Only a participant can end this relationship.");
  }
  if (relationship.ended_at !== null) return { id: relationship.id, endedAt: relationship.ended_at };

  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare(
      "UPDATE relationships SET ended_at = ?, ended_by_uuid = ? WHERE id = ? AND ended_at IS NULL"
    ).bind(now, actor.uuid, relationship.id),
    env.DB.prepare(
      "INSERT INTO relationship_events (id, relationship_id, actor_uuid, event_type, created_at) VALUES (?, ?, ?, 'ENDED', ?)"
    ).bind(randomHex(16), relationship.id, actor.uuid, now)
  ]);
  return { id: relationship.id, endedAt: now };
}

export async function resolvePlayer(env: Env, nameValue: string | null): Promise<unknown> {
  if (!nameValue || !/^[A-Za-z0-9_]{1,16}$/.test(nameValue)) {
    throw new ApiError(400, "invalid_name", "A valid Minecraft player name is required.");
  }
  const player = await env.DB.prepare(
    "SELECT uuid, name, last_seen_at FROM players WHERE lower(name) = lower(?) ORDER BY last_seen_at DESC LIMIT 1"
  ).bind(nameValue).first<{ uuid: string; name: string; last_seen_at: number }>();
  if (!player) throw new ApiError(404, "player_not_registered", "That player has not connected to this family service yet.");
  return { uuid: hyphenateUuid(player.uuid), name: player.name, lastSeenAt: player.last_seen_at };
}

function validateId(value: string): void {
  if (!/^[0-9a-f]{32}$/.test(value)) throw new ApiError(400, "invalid_id", "The relationship ID is invalid.");
}
