import type { Env, ProposalRow, RelationshipRow, RelationshipTerms, SessionPlayer } from "./types";
import { ApiError, hyphenateUuid, normalizeUuid, pairKey, randomHex } from "./util";

export async function getPreferences(env: Env, actor: SessionPlayer): Promise<unknown> {
  const [player, blocks] = await Promise.all([
    env.DB.prepare(
      "SELECT graph_visibility, relationship_terms, custom_relationship_terms FROM players WHERE uuid = ?"
    ).bind(actor.uuid).first<{
      graph_visibility: "DIRECT" | "EXTENDED";
      relationship_terms: RelationshipTerms;
      custom_relationship_terms: string;
    }>(),
    env.DB.prepare(
      `SELECT players.uuid, players.name
         FROM player_blocks JOIN players ON players.uuid = player_blocks.blocked_uuid
        WHERE player_blocks.blocker_uuid = ?
        ORDER BY lower(players.name)`
    ).bind(actor.uuid).all<{ uuid: string; name: string }>()
  ]);
  return {
    graphVisibility: player?.graph_visibility ?? "EXTENDED",
    relationshipTerms: player?.relationship_terms ?? "UNSPECIFIED",
    customRelationshipTerms: parseStoredCustomTerms(player?.custom_relationship_terms),
    blockedPlayers: blocks.results.map(block => ({ uuid: hyphenateUuid(block.uuid), name: block.name }))
  };
}

export async function updatePreferences(
  env: Env,
  actor: SessionPlayer,
  value: unknown
): Promise<unknown> {
  const candidate = value as Record<string, unknown> | null;
  if (!candidate || typeof candidate !== "object" || Array.isArray(candidate)) {
    throw new ApiError(400, "invalid_preferences", "Preferences must be a JSON object.");
  }
  const visibility = candidate.graphVisibility;
  if (visibility !== undefined && visibility !== "DIRECT" && visibility !== "EXTENDED") {
    throw new ApiError(400, "invalid_visibility", "Visibility must be DIRECT or EXTENDED.");
  }
  const terms = candidate.relationshipTerms;
  if (terms !== undefined && !isRelationshipTerms(terms)) {
    throw new ApiError(400, "invalid_relationship_terms",
      "Relationship terms must be UNSPECIFIED, NEUTRAL, MASCULINE, FEMININE, or CUSTOM.");
  }
  const customTerms = candidate.customRelationshipTerms === undefined
    ? undefined
    : validateCustomTerms(candidate.customRelationshipTerms);
  if (visibility === undefined && terms === undefined && customTerms === undefined) {
    throw new ApiError(400, "empty_preferences", "No supported preference was provided.");
  }
  await env.DB.prepare(
    `UPDATE players
        SET graph_visibility = COALESCE(?, graph_visibility),
            relationship_terms = COALESCE(?, relationship_terms),
            custom_relationship_terms = COALESCE(?, custom_relationship_terms)
      WHERE uuid = ?`
  ).bind(
    visibility ?? null,
    terms ?? null,
    customTerms === undefined ? null : JSON.stringify(customTerms),
    actor.uuid
  ).run();
  return getPreferences(env, actor);
}

export async function blockPlayer(env: Env, actor: SessionPlayer, targetValue: unknown): Promise<unknown> {
  const targetUuid = normalizeUuid(targetValue);
  if (targetUuid === actor.uuid) throw new ApiError(409, "self_block", "You cannot block yourself.");
  const target = await env.DB.prepare("SELECT name FROM players WHERE uuid = ?")
    .bind(targetUuid).first<{ name: string }>();
  if (!target) throw new ApiError(404, "player_not_registered", "That player has not connected yet.");

  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare(
      "INSERT OR IGNORE INTO player_blocks (blocker_uuid, blocked_uuid, created_at) VALUES (?, ?, ?)"
    ).bind(actor.uuid, targetUuid, now),
    env.DB.prepare(
      `UPDATE proposals SET status = 'REJECTED', resolved_at = ?
        WHERE pair_key = ? AND status = 'PENDING'`
    ).bind(now, pairKey(actor.uuid, targetUuid))
  ]);
  return { uuid: hyphenateUuid(targetUuid), name: target.name, blocked: true };
}

export async function unblockPlayer(env: Env, actor: SessionPlayer, targetValue: unknown): Promise<unknown> {
  const targetUuid = normalizeUuid(targetValue);
  await env.DB.prepare("DELETE FROM player_blocks WHERE blocker_uuid = ? AND blocked_uuid = ?")
    .bind(actor.uuid, targetUuid).run();
  return { uuid: hyphenateUuid(targetUuid), blocked: false };
}

export async function exportData(env: Env, actor: SessionPlayer): Promise<unknown> {
  const [player, relationships, proposals, blocks] = await Promise.all([
    env.DB.prepare("SELECT * FROM players WHERE uuid = ?")
      .bind(actor.uuid).first(),
    env.DB.prepare("SELECT * FROM relationships WHERE from_uuid = ? OR to_uuid = ? ORDER BY created_at")
      .bind(actor.uuid, actor.uuid).all<RelationshipRow>(),
    env.DB.prepare("SELECT * FROM proposals WHERE initiator_uuid = ? OR target_uuid = ? ORDER BY created_at")
      .bind(actor.uuid, actor.uuid).all<ProposalRow>(),
    env.DB.prepare("SELECT blocked_uuid, created_at FROM player_blocks WHERE blocker_uuid = ? ORDER BY created_at")
      .bind(actor.uuid).all()
  ]);
  return {
    exportedAt: Date.now(),
    player,
    relationships: relationships.results,
    proposals: proposals.results,
    blocks: blocks.results
  };
}

export async function resetData(env: Env, actor: SessionPlayer): Promise<unknown> {
  const now = Date.now();
  const active = await env.DB.prepare(
    "SELECT id FROM relationships WHERE ended_at IS NULL AND (from_uuid = ? OR to_uuid = ?)"
  ).bind(actor.uuid, actor.uuid).all<{ id: string }>();
  const statements: D1PreparedStatement[] = [
    env.DB.prepare(
      "UPDATE relationships SET ended_at = ?, ended_by_uuid = ? WHERE ended_at IS NULL AND (from_uuid = ? OR to_uuid = ?)"
    ).bind(now, actor.uuid, actor.uuid, actor.uuid),
    env.DB.prepare(
      `UPDATE proposals SET status = 'REJECTED', resolved_at = ?
        WHERE status = 'PENDING' AND (initiator_uuid = ? OR target_uuid = ?)`
    ).bind(now, actor.uuid, actor.uuid),
    env.DB.prepare("DELETE FROM player_blocks WHERE blocker_uuid = ?").bind(actor.uuid),
    env.DB.prepare(
      `UPDATE players
          SET graph_visibility = 'EXTENDED',
              relationship_terms = 'UNSPECIFIED',
              custom_relationship_terms = '{}'
        WHERE uuid = ?`
    ).bind(actor.uuid)
  ];
  for (const relationship of active.results) {
    statements.push(env.DB.prepare(
      "INSERT INTO relationship_events (id, relationship_id, actor_uuid, event_type, created_at) VALUES (?, ?, ?, 'ENDED', ?)"
    ).bind(randomHex(16), relationship.id, actor.uuid, now));
  }
  await env.DB.batch(statements);
  return { reset: true, endedRelationships: active.results.length, resetAt: now };
}

const TERM_KEYS = new Set([
  "spouse", "parent", "child", "sibling", "grandparent", "grandchild",
  "aunt_uncle", "niece_nephew", "cousin"
]);

function isRelationshipTerms(value: unknown): value is RelationshipTerms {
  return value === "UNSPECIFIED" || value === "NEUTRAL" || value === "MASCULINE"
    || value === "FEMININE" || value === "CUSTOM";
}

function validateCustomTerms(value: unknown): Record<string, string> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new ApiError(400, "invalid_custom_terms", "Custom relationship terms must be a JSON object.");
  }
  const result: Record<string, string> = {};
  for (const [key, term] of Object.entries(value as Record<string, unknown>)) {
    if (!TERM_KEYS.has(key) || typeof term !== "string") {
      throw new ApiError(400, "invalid_custom_terms", "A custom relationship term has an invalid role.");
    }
    const cleaned = term.trim();
    if (cleaned.length === 0 || cleaned.length > 24) {
      throw new ApiError(400, "invalid_custom_terms", "Custom relationship terms must be 1 to 24 characters.");
    }
    result[key] = cleaned;
  }
  return result;
}

export function parseStoredCustomTerms(value: string | null | undefined): Record<string, string> {
  if (!value) return {};
  try {
    return validateCustomTerms(JSON.parse(value));
  } catch {
    return {};
  }
}
