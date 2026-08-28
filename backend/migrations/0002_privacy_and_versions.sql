ALTER TABLE players
    ADD COLUMN graph_visibility TEXT NOT NULL DEFAULT 'EXTENDED'
    CHECK (graph_visibility IN ('DIRECT', 'EXTENDED'));

ALTER TABLE players
    ADD COLUMN client_version TEXT NOT NULL DEFAULT '';

CREATE TABLE player_blocks (
    blocker_uuid TEXT NOT NULL REFERENCES players(uuid) ON DELETE CASCADE,
    blocked_uuid TEXT NOT NULL REFERENCES players(uuid) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (blocker_uuid, blocked_uuid),
    CHECK (blocker_uuid <> blocked_uuid)
);

CREATE INDEX player_blocks_blocked ON player_blocks(blocked_uuid, blocker_uuid);
