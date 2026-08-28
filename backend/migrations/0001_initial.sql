PRAGMA foreign_keys = ON;

CREATE TABLE players (
    uuid TEXT PRIMARY KEY CHECK (length(uuid) = 32),
    name TEXT NOT NULL CHECK (length(name) BETWEEN 1 AND 16),
    created_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
);

CREATE INDEX players_name_ci ON players(lower(name));

CREATE TABLE auth_challenges (
    id TEXT PRIMARY KEY CHECK (length(id) = 32),
    player_uuid TEXT NOT NULL CHECK (length(player_uuid) = 32),
    player_name TEXT NOT NULL CHECK (length(player_name) BETWEEN 1 AND 16),
    server_id TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    used_at INTEGER
);

CREATE INDEX auth_challenges_player_created ON auth_challenges(player_uuid, created_at DESC);
CREATE INDEX auth_challenges_expiry ON auth_challenges(expires_at);

CREATE TABLE sessions (
    token_hash TEXT PRIMARY KEY CHECK (length(token_hash) = 64),
    player_uuid TEXT NOT NULL REFERENCES players(uuid) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
);

CREATE INDEX sessions_player ON sessions(player_uuid);
CREATE INDEX sessions_expiry ON sessions(expires_at);

CREATE TABLE proposals (
    id TEXT PRIMARY KEY CHECK (length(id) = 32),
    type TEXT NOT NULL CHECK (type IN ('MARRIAGE', 'ADOPTION')),
    pair_key TEXT NOT NULL,
    initiator_uuid TEXT NOT NULL REFERENCES players(uuid),
    target_uuid TEXT NOT NULL REFERENCES players(uuid),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    created_at INTEGER NOT NULL,
    resolved_at INTEGER,
    CHECK (initiator_uuid <> target_uuid)
);

CREATE UNIQUE INDEX one_pending_proposal_per_pair
    ON proposals(type, pair_key) WHERE status = 'PENDING';
CREATE INDEX proposals_initiator_status ON proposals(initiator_uuid, status, created_at DESC);
CREATE INDEX proposals_target_status ON proposals(target_uuid, status, created_at DESC);

CREATE TABLE relationships (
    id TEXT PRIMARY KEY CHECK (length(id) = 32),
    type TEXT NOT NULL CHECK (type IN ('MARRIAGE', 'ADOPTION')),
    pair_key TEXT NOT NULL,
    from_uuid TEXT NOT NULL REFERENCES players(uuid),
    to_uuid TEXT NOT NULL REFERENCES players(uuid),
    created_at INTEGER NOT NULL,
    ended_at INTEGER,
    ended_by_uuid TEXT REFERENCES players(uuid),
    CHECK (from_uuid <> to_uuid),
    CHECK ((ended_at IS NULL AND ended_by_uuid IS NULL) OR (ended_at IS NOT NULL AND ended_by_uuid IS NOT NULL))
);

CREATE UNIQUE INDEX one_active_relationship_per_pair
    ON relationships(type, pair_key) WHERE ended_at IS NULL;
CREATE INDEX relationships_from_active ON relationships(from_uuid, ended_at);
CREATE INDEX relationships_to_active ON relationships(to_uuid, ended_at);

CREATE TABLE relationship_events (
    id TEXT PRIMARY KEY CHECK (length(id) = 32),
    relationship_id TEXT NOT NULL REFERENCES relationships(id),
    actor_uuid TEXT NOT NULL REFERENCES players(uuid),
    event_type TEXT NOT NULL CHECK (event_type IN ('CREATED', 'ENDED')),
    created_at INTEGER NOT NULL
);

CREATE INDEX relationship_events_relationship ON relationship_events(relationship_id, created_at);
