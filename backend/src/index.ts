import { authenticate, completeChallenge, createChallenge } from "./auth";
import { createProposal, endRelationship, resolvePlayer, resolveProposal } from "./relationships";
import { blockPlayer, exportData, getPreferences, resetData, unblockPlayer, updatePreferences } from "./privacy";
import { getState } from "./state";
import type { Env } from "./types";
import { ApiError, json, readJson } from "./util";

const PROPOSAL_ACTION = /^\/v1\/proposals\/([0-9a-f]{32})\/(accept|reject)$/;
const RELATIONSHIP = /^\/v1\/relationships\/([0-9a-f]{32})$/;
const BLOCK = /^\/v1\/blocks\/([0-9a-f-]{32,36})$/;

const worker = {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    try {
      return await route(request, env, ctx);
    } catch (error) {
      if (error instanceof ApiError) {
        return json({ error: { code: error.code, message: error.message } }, error.status);
      }
      console.error("Unhandled API error", error);
      return json({ error: { code: "internal_error", message: "The family service encountered an error." } }, 500);
    }
  }
} satisfies ExportedHandler<Env>;

async function route(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
  const url = new URL(request.url);
  if (request.method === "GET" && url.pathname === "/v1/health") {
    return json({
      status: "ok",
      service: "cursed-marriage",
      apiVersion: 2,
      modVersion: "0.6.0",
      minimumClientVersion: "0.3.2"
    });
  }
  if (request.method === "POST" && url.pathname === "/v1/auth/challenge") {
    const body = await readJson(request);
    return json(await createChallenge(env, body.uuid, body.name), 201);
  }
  if (request.method === "POST" && url.pathname === "/v1/auth/complete") {
    const body = await readJson(request);
    return json(await completeChallenge(env, body.challengeId, body.proof));
  }

  const actor = await authenticate(request, env, ctx);
  if (request.method === "GET" && url.pathname === "/v1/state") {
    return json(await getState(env, actor));
  }
  if (request.method === "GET" && url.pathname === "/v1/players/resolve") {
    return json(await resolvePlayer(env, url.searchParams.get("name")));
  }
  if (request.method === "GET" && url.pathname === "/v1/preferences") {
    return json(await getPreferences(env, actor));
  }
  if (request.method === "PUT" && url.pathname === "/v1/preferences") {
    const body = await readJson(request);
    return json(await updatePreferences(env, actor, body));
  }
  if (request.method === "POST" && url.pathname === "/v1/blocks") {
    const body = await readJson(request);
    return json(await blockPlayer(env, actor, body.targetUuid), 201);
  }
  const blockMatch = BLOCK.exec(url.pathname);
  if (request.method === "DELETE" && blockMatch) {
    return json(await unblockPlayer(env, actor, blockMatch[1]!));
  }
  if (request.method === "GET" && url.pathname === "/v1/data/export") {
    return json(await exportData(env, actor));
  }
  if (request.method === "DELETE" && url.pathname === "/v1/data" && url.searchParams.get("confirm") === "RESET") {
    return json(await resetData(env, actor));
  }
  if (request.method === "POST" && url.pathname === "/v1/proposals") {
    const body = await readJson(request);
    return json(await createProposal(env, actor, body.targetUuid, body.type), 201);
  }

  const proposalMatch = PROPOSAL_ACTION.exec(url.pathname);
  if (request.method === "POST" && proposalMatch) {
    return json(await resolveProposal(env, actor, proposalMatch[1]!, proposalMatch[2] === "accept"));
  }
  const relationshipMatch = RELATIONSHIP.exec(url.pathname);
  if (request.method === "DELETE" && relationshipMatch) {
    return json(await endRelationship(env, actor, relationshipMatch[1]!));
  }
  throw new ApiError(404, "not_found", "No API route matches this request.");
}

export default worker;
