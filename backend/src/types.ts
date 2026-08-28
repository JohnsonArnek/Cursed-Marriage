export interface Env {
  DB: D1Database;
}

export type RelationshipType = "MARRIAGE" | "ADOPTION";
export type RelationshipTerms = "UNSPECIFIED" | "NEUTRAL" | "MASCULINE" | "FEMININE" | "CUSTOM";

export interface PlayerRow {
  uuid: string;
  name: string;
  created_at: number;
  last_seen_at: number;
  graph_visibility: "DIRECT" | "EXTENDED";
  client_version: string;
  relationship_terms: RelationshipTerms;
  custom_relationship_terms: string;
}

export interface SessionPlayer {
  uuid: string;
  name: string;
}

export interface ProposalRow {
  id: string;
  type: RelationshipType;
  pair_key: string;
  initiator_uuid: string;
  target_uuid: string;
  status: "PENDING" | "ACCEPTED" | "REJECTED";
  created_at: number;
  resolved_at: number | null;
}

export interface RelationshipRow {
  id: string;
  type: RelationshipType;
  pair_key: string;
  from_uuid: string;
  to_uuid: string;
  created_at: number;
  ended_at: number | null;
  ended_by_uuid: string | null;
}

export interface MojangProfile {
  id: string;
  name: string;
}
