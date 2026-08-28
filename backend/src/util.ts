const UUID_PATTERN = /^[0-9a-f]{32}$/;
const NAME_PATTERN = /^[A-Za-z0-9_]{1,16}$/;

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string
  ) {
    super(message);
  }
}

export function normalizeUuid(value: unknown): string {
  if (typeof value !== "string") throw new ApiError(400, "invalid_uuid", "A Minecraft UUID is required.");
  const normalized = value.replaceAll("-", "").toLowerCase();
  if (!UUID_PATTERN.test(normalized)) throw new ApiError(400, "invalid_uuid", "The Minecraft UUID is invalid.");
  return normalized;
}

export function hyphenateUuid(value: string): string {
  const uuid = normalizeUuid(value);
  return `${uuid.slice(0, 8)}-${uuid.slice(8, 12)}-${uuid.slice(12, 16)}-${uuid.slice(16, 20)}-${uuid.slice(20)}`;
}

export function validateName(value: unknown): string {
  if (typeof value !== "string" || !NAME_PATTERN.test(value)) {
    throw new ApiError(400, "invalid_name", "The Minecraft player name is invalid.");
  }
  return value;
}

export function validateType(value: unknown): "MARRIAGE" | "ADOPTION" {
  if (value !== "MARRIAGE" && value !== "ADOPTION") {
    throw new ApiError(400, "invalid_type", "Relationship type must be MARRIAGE or ADOPTION.");
  }
  return value;
}

export function pairKey(first: string, second: string): string {
  return [normalizeUuid(first), normalizeUuid(second)].sort().join(":");
}

export function randomHex(bytes: number): string {
  const data = new Uint8Array(bytes);
  crypto.getRandomValues(data);
  return Array.from(data, byte => byte.toString(16).padStart(2, "0")).join("");
}

export function randomToken(): string {
  const data = new Uint8Array(32);
  crypto.getRandomValues(data);
  let binary = "";
  for (const byte of data) binary += String.fromCharCode(byte);
  return `cmf_${btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "")}`;
}

export async function sha256(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, "0")).join("");
}

export async function readJson(request: Request): Promise<Record<string, unknown>> {
  const type = request.headers.get("content-type") ?? "";
  if (!type.toLowerCase().includes("application/json")) {
    throw new ApiError(415, "json_required", "Content-Type must be application/json.");
  }
  try {
    const body: unknown = await request.json();
    if (body === null || typeof body !== "object" || Array.isArray(body)) throw new Error("not an object");
    return body as Record<string, unknown>;
  } catch {
    throw new ApiError(400, "invalid_json", "The request body is not valid JSON.");
  }
}

export function json(body: unknown, status = 200): Response {
  return Response.json(body, {
    status,
    headers: {
      "cache-control": "no-store",
      "content-type": "application/json; charset=utf-8",
      "x-content-type-options": "nosniff"
    }
  });
}
