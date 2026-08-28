import { env } from "cloudflare:workers";
import { beforeEach, describe, expect, it } from "vitest";
import { completeChallenge } from "../src/auth";

const UUID = "11111111111111111111111111111111";
const CHALLENGE_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
const SERVER_ID = "cmf-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

beforeEach(async () => {
  await env.DB.batch([
    env.DB.prepare("DELETE FROM sessions"),
    env.DB.prepare("DELETE FROM auth_challenges"),
    env.DB.prepare("DELETE FROM players")
  ]);
});

describe("Minecraft profile key verification", () => {
  it("issues a session for a Mojang-certified key that signs the challenge", async () => {
    const root = await rsaKeyPair("SHA-1");
    const profile = await rsaKeyPair("SHA-256");
    const profilePublicKey = new Uint8Array(await crypto.subtle.exportKey("spki", profile.publicKey));
    const rootPublicKey = new Uint8Array(await crypto.subtle.exportKey("spki", root.publicKey));
    const expiresAt = Date.now() + 60 * 60 * 1000;
    const certificateSignature = new Uint8Array(await crypto.subtle.sign(
      { name: "RSASSA-PKCS1-v1_5" },
      root.privateKey,
      certificatePayload(UUID, expiresAt, profilePublicKey)
    ));
    const challengeSignature = new Uint8Array(await crypto.subtle.sign(
      { name: "RSASSA-PKCS1-v1_5" },
      profile.privateKey,
      new TextEncoder().encode(`CMF-AUTH-1\n${CHALLENGE_ID}\n${SERVER_ID}`)
    ));
    const profilePropertyValue = base64(new TextEncoder().encode(JSON.stringify({
      timestamp: Date.now(),
      profileId: UUID,
      profileName: "Alice",
      textures: {}
    })));
    const profilePropertySignature = new Uint8Array(await crypto.subtle.sign(
      { name: "RSASSA-PKCS1-v1_5" },
      root.privateKey,
      new TextEncoder().encode(profilePropertyValue)
    ));

    const now = Date.now();
    await env.DB.prepare(
      `INSERT INTO auth_challenges
         (id, player_uuid, player_name, server_id, created_at, expires_at)
       VALUES (?, ?, 'Alice', ?, ?, ?)`
    ).bind(CHALLENGE_ID, UUID, SERVER_ID, now, now + 120_000).run();

    const result = await completeChallenge(env, CHALLENGE_ID, {
      expiresAt,
      publicKey: base64(profilePublicKey),
      keySignature: base64(certificateSignature),
      challengeSignature: base64(challengeSignature),
      profilePropertyValue,
      profilePropertySignature: base64(profilePropertySignature)
    }, {
      playerCertificateKeys: [base64(rootPublicKey)],
      profilePropertyKeys: [base64(rootPublicKey)]
    }) as { token: string; player: { name: string } };

    expect(result.token).toMatch(/^cmf_/);
    expect(result.player.name).toBe("Alice");
    await expect(env.DB.prepare("SELECT name FROM players WHERE uuid = ?").bind(UUID).first())
      .resolves.toMatchObject({ name: "Alice" });
  });

  it("rejects a missing profile key proof", async () => {
    const now = Date.now();
    await env.DB.prepare(
      `INSERT INTO auth_challenges
         (id, player_uuid, player_name, server_id, created_at, expires_at)
       VALUES (?, ?, 'Alice', ?, ?, ?)`
    ).bind(CHALLENGE_ID, UUID, SERVER_ID, now, now + 120_000).run();

    await expect(completeChallenge(env, CHALLENGE_ID, null)).rejects.toMatchObject({
      status: 400,
      code: "invalid_key_proof"
    });
  });
});

async function rsaKeyPair(hash: "SHA-1" | "SHA-256"): Promise<CryptoKeyPair> {
  return crypto.subtle.generateKey({
    name: "RSASSA-PKCS1-v1_5",
    modulusLength: 2048,
    publicExponent: new Uint8Array([1, 0, 1]),
    hash
  }, true, ["sign", "verify"]) as Promise<CryptoKeyPair>;
}

function certificatePayload(uuid: string, expiresAt: number, publicKey: Uint8Array): Uint8Array {
  const payload = new Uint8Array(24 + publicKey.length);
  for (let index = 0; index < 16; index++) {
    payload[index] = Number.parseInt(uuid.slice(index * 2, index * 2 + 2), 16);
  }
  new DataView(payload.buffer).setBigInt64(16, BigInt(expiresAt), false);
  payload.set(publicKey, 24);
  return payload;
}

function base64(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}
