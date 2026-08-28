package dev.cursedmarriage.model;

import java.util.UUID;

public record Relative(UUID uuid, String name, String role, RelationshipType type) {
}
