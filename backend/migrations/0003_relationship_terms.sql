ALTER TABLE players
    ADD COLUMN relationship_terms TEXT NOT NULL DEFAULT 'UNSPECIFIED'
    CHECK (relationship_terms IN ('UNSPECIFIED', 'NEUTRAL', 'MASCULINE', 'FEMININE', 'CUSTOM'));

ALTER TABLE players
    ADD COLUMN custom_relationship_terms TEXT NOT NULL DEFAULT '{}';
