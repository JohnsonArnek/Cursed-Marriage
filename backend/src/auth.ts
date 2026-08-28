import type { Env, MojangProfile, SessionPlayer } from "./types";
import {
  MINECRAFT_VERIFICATION_KEYS,
  type MinecraftVerificationKeys
} from "./minecraft-keys";
import {
  ApiError,
  normalizeUuid,
  randomHex,
  randomToken,
  sha256,
  validateName
} from "./util";

const CHALLENGE_LIFETIME_MS = 2 * 60 * 1000;
const SESSION_LIFETIME_MS = 30 * 24 * 60 * 60 * 1000;
const CERTIFICATE_GRACE_MS = 8 * 60 * 60 * 1000;
const PROOF_PREFIX = "CMF-AUTH-1";

interface ChallengeRow {
  id: string;
  player_uuid: string;
  player_name: string;
  server_id: string;
  created_at: number;
  expires_at: number;
  used_at: number | null;
}

interface SessionRow {
  uuid: string;
  name: string;
  expires_at: number;
}

interface ProfileKeyProof {
  expiresAt: number;
  publicKey: string;
  keySignature: string;
  challengeSignature: string;
  profilePropertyValue: string;
  profilePropertySignature: string;
}

interface TextureProfile {
  profileId?: string;
  profileName?: string;
}

export async function createChallenge(env: Env, uuidValue: unknown, nameValue: unknown): Promise<unknown> {
  const uuid = normalizeUuid(uuidValue);
  const name = validateName(nameValue);
  const now = Date.now();

  const recent = await env.DB.prepare(
    "SELECT COUNT(*) AS count FROM auth_challenges WHERE player_uuid = ? AND created_at > ?"
  ).bind(uuid, now - 5 * 60 * 1000).first<{ count: number }>();
  if ((recent?.count ?? 0) >= 5) {
    throw new ApiError(429, "challenge_rate_limited", "Too many authentication attempts. Try again shortly.");
  }

  const id = randomHex(16);
  const serverId = `cmf-${randomHex(16)}`;
  const expiresAt = now + CHALLENGE_LIFETIME_MS;
  await env.DB.prepare(
    `INSERT INTO auth_challenges
       (id, player_uuid, player_name, server_id, created_at, expires_at)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).bind(id, uuid, name, serverId, now, expiresAt).run();

  return { challengeId: id, serverId, expiresAt };
}

export async function completeChallenge(
  env: Env,
  challengeIdValue: unknown,
  proofValue: unknown,
  verificationKeys: MinecraftVerificationKeys = MINECRAFT_VERIFICATION_KEYS
): Promise<unknown> {
  if (typeof challengeIdValue !== "string" || !/^[0-9a-f]{32}$/.test(challengeIdValue)) {
    throw new ApiError(400, "invalid_challenge", "The authentication challenge is invalid.");
  }

  const challenge = await env.DB.prepare(
    "SELECT * FROM auth_challenges WHERE id = ?"
  ).bind(challengeIdValue).first<ChallengeRow>();
  if (!challenge || challenge.used_at !== null || challenge.expires_at < Date.now()) {
    throw new ApiError(410, "challenge_expired", "The authentication challenge has expired.");
  }

  const profile = await verifyProfileKeyProof(challenge, proofValue, verificationKeys);
  if (profile.name.toLowerCase() !== challenge.player_name.toLowerCase()) {
    throw new ApiError(403, "identity_mismatch", "The verified Minecraft profile does not match the challenge.");
  }

  const now = Date.now();
  const claimed = await env.DB.prepare(
    "UPDATE auth_challenges SET used_at = ? WHERE id = ? AND used_at IS NULL RETURNING id"
  ).bind(now, challenge.id).first<{ id: string }>();
  if (!claimed) {
    throw new ApiError(410, "challenge_expired", "The authentication challenge has already been used.");
  }

  const token = randomToken();
  const tokenHash = await sha256(token);
  const expiresAt = now + SESSION_LIFETIME_MS;

  await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO players (uuid, name, created_at, last_seen_at)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, last_seen_at = excluded.last_seen_at`
    ).bind(challenge.player_uuid, profile.name, now, now),
    env.DB.prepare(
      "INSERT INTO sessions (token_hash, player_uuid, created_at, expires_at, last_seen_at) VALUES (?, ?, ?, ?, ?)"
    ).bind(tokenHash, challenge.player_uuid, now, expiresAt, now)
  ]);

  return {
    token,
    expiresAt,
    player: { uuid: hyphenated(challenge.player_uuid), name: profile.name }
  };
}

export async function authenticate(request: Request, env: Env, ctx: ExecutionContext): Promise<SessionPlayer> {
  const authorization = request.headers.get("authorization");
  if (!authorization?.startsWith("Bearer ")) {
    throw new ApiError(401, "authentication_required", "A bearer token is required.");
  }
  const token = authorization.slice("Bearer ".length);
  if (!/^cmf_[A-Za-z0-9_-]{40,}$/.test(token)) {
    throw new ApiError(401, "invalid_token", "The bearer token is invalid.");
  }

  const tokenHash = await sha256(token);
  const row = await env.DB.prepare(
    `SELECT players.uuid, players.name, sessions.expires_at
       FROM sessions JOIN players ON players.uuid = sessions.player_uuid
      WHERE sessions.token_hash = ?`
  ).bind(tokenHash).first<SessionRow>();
  if (!row || row.expires_at < Date.now()) {
    throw new ApiError(401, "session_expired", "The login session has expired.");
  }

  const now = Date.now();
  const versionHeader = request.headers.get("x-cursed-marriage-version") ?? "";
  const clientVersion = /^\d+\.\d+\.\d+$/.test(versionHeader) ? versionHeader : "";
  ctx.waitUntil(env.DB.batch([
    env.DB.prepare("UPDATE sessions SET last_seen_at = ? WHERE token_hash = ?").bind(now, tokenHash),
    env.DB.prepare(
      `UPDATE players
          SET last_seen_at = ?,
              client_version = CASE WHEN ? <> '' THEN ? ELSE client_version END
        WHERE uuid = ?`
    ).bind(now, clientVersion, clientVersion, row.uuid)
  ]).then(() => undefined));
  return { uuid: row.uuid, name: row.name };
}

async function verifyProfileKeyProof(
  challenge: ChallengeRow,
  proofValue: unknown,
  verificationKeys: MinecraftVerificationKeys
): Promise<MojangProfile> {
  const proof = parseProof(proofValue);
  if (proof.expiresAt + CERTIFICATE_GRACE_MS < Date.now()) {
    throw new ApiError(403, "profile_key_expired", "Your Minecraft profile key has expired.");
  }

  const profileKeyBytes = decodeBase64(proof.publicKey, 1024, "publicKey");
  const certificateSignature = decodeBase64(proof.keySignature, 1024, "keySignature");
  const challengeSignature = decodeBase64(proof.challengeSignature, 1024, "challengeSignature");
  const propertySignature = decodeBase64(proof.profilePropertySignature, 1024, "profilePropertySignature");

  const certificatePayload = profileCertificatePayload(
    challenge.player_uuid,
    proof.expiresAt,
    profileKeyBytes
  );
  let certificateValid = false;
  for (const encodedRootKey of verificationKeys.playerCertificateKeys) {
    const rootKeyBytes = decodeBase64(encodedRootKey, 2048, "playerCertificateKey");
    const rootKey = await crypto.subtle.importKey(
      "spki",
      rootKeyBytes,
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-1" },
      false,
      ["verify"]
    );
    if (await crypto.subtle.verify(
      { name: "RSASSA-PKCS1-v1_5" },
      rootKey,
      certificateSignature,
      certificatePayload
    )) {
      certificateValid = true;
      break;
    }
  }
  if (!certificateValid) {
    throw new ApiError(403, "invalid_profile_certificate", "Minecraft rejected the profile key certificate.");
  }

  const profileKey = await crypto.subtle.importKey(
    "spki",
    profileKeyBytes,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );
  const signedChallenge = challengeProofPayload(challenge.id, challenge.server_id);
  const proofValid = await crypto.subtle.verify(
    { name: "RSASSA-PKCS1-v1_5" },
    profileKey,
    challengeSignature,
    signedChallenge
  );
  if (!proofValid) {
    throw new ApiError(403, "invalid_challenge_signature", "The Minecraft profile key did not sign this challenge.");
  }

  const propertyValid = await verifyWithAnyRoot(
    verificationKeys.profilePropertyKeys,
    new TextEncoder().encode(proof.profilePropertyValue),
    propertySignature
  );
  if (!propertyValid) {
    throw new ApiError(403, "invalid_profile_property", "Minecraft rejected the signed profile property.");
  }
  const profile = decodeTextureProfile(proof.profilePropertyValue);
  if (normalizeUuid(profile.id) !== challenge.player_uuid) {
    throw new ApiError(403, "identity_mismatch", "The verified Minecraft profile does not match the challenge.");
  }
  return profile;
}

function parseProof(value: unknown): ProfileKeyProof {
  const candidate = value as Partial<ProfileKeyProof> | null;
  if (!candidate || typeof candidate !== "object"
    || !Number.isSafeInteger(candidate.expiresAt)
    || typeof candidate.publicKey !== "string"
    || typeof candidate.keySignature !== "string"
    || typeof candidate.challengeSignature !== "string"
    || typeof candidate.profilePropertyValue !== "string"
    || typeof candidate.profilePropertySignature !== "string") {
    throw new ApiError(400, "invalid_key_proof", "A valid Minecraft profile key proof is required.");
  }
  return candidate as ProfileKeyProof;
}

async function verifyWithAnyRoot(
  encodedKeys: readonly string[],
  payload: Uint8Array,
  signature: Uint8Array
): Promise<boolean> {
  for (const encodedKey of encodedKeys) {
    const keyBytes = decodeBase64(encodedKey, 2048, "mojangRootKey");
    const key = await crypto.subtle.importKey(
      "spki",
      keyBytes,
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-1" },
      false,
      ["verify"]
    );
    if (await crypto.subtle.verify(
      { name: "RSASSA-PKCS1-v1_5" },
      key,
      signature,
      payload
    )) return true;
  }
  return false;
}

function decodeTextureProfile(value: string): MojangProfile {
  const decoded = decodeBase64(value, 32 * 1024, "profilePropertyValue");
  let body: TextureProfile;
  try {
    body = JSON.parse(new TextDecoder().decode(decoded)) as TextureProfile;
  } catch {
    throw new ApiError(400, "invalid_profile_property", "The signed Minecraft profile property is invalid.");
  }
  if (typeof body.profileId !== "string" || typeof body.profileName !== "string") {
    throw new ApiError(400, "invalid_profile_property", "The signed Minecraft profile property has no identity.");
  }
  return { id: body.profileId, name: validateName(body.profileName) };
}

function decodeBase64(value: string, maxBytes: number, field: string): Uint8Array {
  if (value.length === 0 || value.length > maxBytes * 2 || !/^[A-Za-z0-9+/]+={0,2}$/.test(value)) {
    throw new ApiError(400, "invalid_key_proof", `${field} is not valid base64.`);
  }
  try {
    const binary = atob(value);
    if (binary.length > maxBytes) throw new Error("too large");
    return Uint8Array.from(binary, character => character.charCodeAt(0));
  } catch {
    throw new ApiError(400, "invalid_key_proof", `${field} is not valid base64.`);
  }
}

function profileCertificatePayload(uuid: string, expiresAt: number, publicKey: Uint8Array): Uint8Array {
  const payload = new Uint8Array(24 + publicKey.length);
  const view = new DataView(payload.buffer);
  const normalized = normalizeUuid(uuid);
  for (let index = 0; index < 16; index++) {
    payload[index] = Number.parseInt(normalized.slice(index * 2, index * 2 + 2), 16);
  }
  view.setBigInt64(16, BigInt(expiresAt), false);
  payload.set(publicKey, 24);
  return payload;
}

function challengeProofPayload(challengeId: string, serverId: string): Uint8Array {
  return new TextEncoder().encode(`${PROOF_PREFIX}\n${challengeId}\n${serverId}`);
}

function hyphenated(uuid: string): string {
  return `${uuid.slice(0, 8)}-${uuid.slice(8, 12)}-${uuid.slice(12, 16)}-${uuid.slice(16, 20)}-${uuid.slice(20)}`;
}
