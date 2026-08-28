import { env } from "cloudflare:workers";
import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { beforeEach, describe, expect, it } from "vitest";
import worker from "../src";
import { sha256 } from "../src/util";

const ALICE_UUID = "11111111111111111111111111111111";
const BOB_UUID = "22222222222222222222222222222222";
const CAROL_UUID = "33333333333333333333333333333333";
const DAVE_UUID = "44444444444444444444444444444444";
const ERIN_UUID = "55555555555555555555555555555555";
const ALICE_TOKEN = "cmf_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
const BOB_TOKEN = "cmf_BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";

beforeEach(async () => {
  await env.DB.batch([
    env.DB.prepare("DELETE FROM player_blocks"),
    env.DB.prepare("DELETE FROM relationship_events"),
    env.DB.prepare("DELETE FROM relationships"),
    env.DB.prepare("DELETE FROM proposals"),
    env.DB.prepare("DELETE FROM sessions"),
    env.DB.prepare("DELETE FROM auth_challenges"),
    env.DB.prepare("DELETE FROM players")
  ]);
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare("INSERT INTO players (uuid, name, created_at, last_seen_at) VALUES (?, 'Alice', ?, ?)")
      .bind(ALICE_UUID, now, now),
    env.DB.prepare("INSERT INTO players (uuid, name, created_at, last_seen_at) VALUES (?, 'Bob', ?, ?)")
      .bind(BOB_UUID, now, now),
    env.DB.prepare("INSERT INTO sessions (token_hash, player_uuid, created_at, expires_at, last_seen_at) VALUES (?, ?, ?, ?, ?)")
      .bind(await sha256(ALICE_TOKEN), ALICE_UUID, now, now + 60_000, now),
    env.DB.prepare("INSERT INTO sessions (token_hash, player_uuid, created_at, expires_at, last_seen_at) VALUES (?, ?, ?, ?, ?)")
      .bind(await sha256(BOB_TOKEN), BOB_UUID, now, now + 60_000, now)
  ]);
});

describe("family API", () => {
  it("serves health without authentication", async () => {
    const response = await call("/v1/health");
    expect(response.status).toBe(200);
    expect(await response.json()).toMatchObject({ status: "ok", service: "cursed-marriage" });
  });

  it("requires authentication for state", async () => {
    const response = await call("/v1/state");
    expect(response.status).toBe(401);
  });

  it("creates, accepts, synchronizes, and ends a marriage", async () => {
    const proposalResponse = await call("/v1/proposals", {
      method: "POST",
      token: ALICE_TOKEN,
      body: { targetUuid: BOB_UUID, type: "MARRIAGE" }
    });
    expect(proposalResponse.status).toBe(201);
    const proposal = await proposalResponse.json<{ id: string }>();

    const bobPending = await call("/v1/state", { token: BOB_TOKEN });
    const pendingState = await bobPending.json<{ pendingProposals: Array<{ id: string; direction: string }> }>();
    expect(pendingState.pendingProposals).toContainEqual(expect.objectContaining({
      id: proposal.id,
      direction: "INCOMING"
    }));

    const accepted = await call(`/v1/proposals/${proposal.id}/accept`, {
      method: "POST",
      token: BOB_TOKEN,
      body: {}
    });
    expect(accepted.status).toBe(200);

    const aliceStateResponse = await call("/v1/state", { token: ALICE_TOKEN });
    const aliceState = await aliceStateResponse.json<{ relationships: Array<{ id: string; type: string }> }>();
    expect(aliceState.relationships).toContainEqual(expect.objectContaining({ id: proposal.id, type: "MARRIAGE" }));

    const ended = await call(`/v1/relationships/${proposal.id}`, {
      method: "DELETE",
      token: BOB_TOKEN
    });
    expect(ended.status).toBe(200);

    const aliceEndedStateResponse = await call("/v1/state", { token: ALICE_TOKEN });
    const aliceEndedState = await aliceEndedStateResponse.json<{ relationships: unknown[] }>();
    expect(aliceEndedState.relationships).toHaveLength(0);
  });

  it("returns the connected family graph needed for extended relatives", async () => {
    const now = Date.now();
    await env.DB.batch([
      env.DB.prepare("INSERT INTO players (uuid, name, created_at, last_seen_at) VALUES (?, 'Carol', ?, ?)")
        .bind(CAROL_UUID, now, now),
      env.DB.prepare("INSERT INTO players (uuid, name, created_at, last_seen_at) VALUES (?, 'Dave', ?, ?)")
        .bind(DAVE_UUID, now, now),
      env.DB.prepare("INSERT INTO players (uuid, name, created_at, last_seen_at) VALUES (?, 'Erin', ?, ?)")
        .bind(ERIN_UUID, now, now),
      familyEdge("3".repeat(31) + "1", "carol-bob", CAROL_UUID, BOB_UUID, now),
      familyEdge("3".repeat(31) + "2", "bob-alice", BOB_UUID, ALICE_UUID, now + 1),
      familyEdge("3".repeat(31) + "3", "carol-dave", CAROL_UUID, DAVE_UUID, now + 2),
      familyEdge("3".repeat(31) + "4", "dave-erin", DAVE_UUID, ERIN_UUID, now + 3)
    ]);

    const response = await call("/v1/state", { token: ALICE_TOKEN });
    const state = await response.json<{
      relationships: unknown[];
      people: Array<{ name: string }>;
    }>();
    expect(response.status).toBe(200);
    expect(state.relationships).toHaveLength(4);
    expect(state.people.map(person => person.name)).toEqual(expect.arrayContaining([
      "Alice", "Bob", "Carol", "Dave", "Erin"
    ]));

    await env.DB.prepare("UPDATE players SET graph_visibility = 'DIRECT' WHERE uuid = ?")
      .bind(BOB_UUID).run();
    const privateResponse = await call("/v1/state", { token: ALICE_TOKEN });
    const privateState = await privateResponse.json<{ relationships: unknown[] }>();
    expect(privateState.relationships).toHaveLength(1);
  });

  it("blocks proposals and supports preferences, export, and confirmed reset", async () => {
    const preferenceResponse = await call("/v1/preferences", {
      method: "PUT",
      token: BOB_TOKEN,
      body: {
        graphVisibility: "DIRECT",
        relationshipTerms: "FEMININE",
        customRelationshipTerms: { parent: "Mama" }
      }
    });
    expect(await preferenceResponse.json()).toMatchObject({
      graphVisibility: "DIRECT",
      relationshipTerms: "FEMININE",
      customRelationshipTerms: { parent: "Mama" }
    });

    const preferenceState = await call("/v1/state", { token: BOB_TOKEN });
    const profile = await preferenceState.json<{
      people: Array<{ uuid: string; relationshipTerms: string; customRelationshipTerms: Record<string, string> }>;
    }>();
    expect(profile.people.find(person => person.uuid.replaceAll("-", "") === BOB_UUID)).toMatchObject({
      relationshipTerms: "FEMININE",
      customRelationshipTerms: { parent: "Mama" }
    });

    const blocked = await call("/v1/blocks", {
      method: "POST",
      token: BOB_TOKEN,
      body: { targetUuid: ALICE_UUID }
    });
    expect(blocked.status).toBe(201);
    const refused = await call("/v1/proposals", {
      method: "POST",
      token: ALICE_TOKEN,
      body: { targetUuid: BOB_UUID, type: "MARRIAGE" }
    });
    expect(refused.status).toBe(403);
    expect(await refused.json()).toMatchObject({ error: { code: "player_blocked" } });

    const unblocked = await call(`/v1/blocks/${ALICE_UUID}`, { method: "DELETE", token: BOB_TOKEN });
    expect(unblocked.status).toBe(200);
    const proposalResponse = await call("/v1/proposals", {
      method: "POST",
      token: ALICE_TOKEN,
      body: { targetUuid: BOB_UUID, type: "MARRIAGE" }
    });
    const proposal = await proposalResponse.json<{ id: string }>();
    await call(`/v1/proposals/${proposal.id}/accept`, { method: "POST", token: BOB_TOKEN, body: {} });

    const exported = await call("/v1/data/export", { token: ALICE_TOKEN });
    const exportedData = await exported.json<{ relationships: unknown[] }>();
    expect(exportedData.relationships).toHaveLength(1);

    const reset = await call("/v1/data?confirm=RESET", { method: "DELETE", token: ALICE_TOKEN });
    expect(await reset.json()).toMatchObject({ reset: true, endedRelationships: 1 });
    const stateResponse = await call("/v1/state", { token: ALICE_TOKEN });
    const state = await stateResponse.json<{ relationships: unknown[]; pendingProposals: unknown[] }>();
    expect(state.relationships).toHaveLength(0);
    expect(state.pendingProposals).toHaveLength(0);
  });
});

function familyEdge(id: string, pairKey: string, fromUuid: string, toUuid: string, createdAt: number): D1PreparedStatement {
  return env.DB.prepare(
    `INSERT INTO relationships (id, type, pair_key, from_uuid, to_uuid, created_at)
     VALUES (?, 'ADOPTION', ?, ?, ?, ?)`
  ).bind(id, pairKey, fromUuid, toUuid, createdAt);
}

async function call(
  path: string,
  options: { method?: string; token?: string; body?: unknown } = {}
): Promise<Response> {
  const headers = new Headers();
  if (options.token) headers.set("authorization", `Bearer ${options.token}`);
  if (options.body !== undefined) headers.set("content-type", "application/json");
  const request = new Request(`https://api.example${path}`, {
    method: options.method ?? "GET",
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body)
  });
  const ctx = createExecutionContext();
  const response = await worker.fetch(request, env, ctx);
  await waitOnExecutionContext(ctx);
  return response;
}
