package dev.cursedmarriage.model;

import java.util.Locale;

public enum RelationshipTerms {
    UNSPECIFIED,
    NEUTRAL,
    MASCULINE,
    FEMININE,
    CUSTOM;

    public static RelationshipTerms parse(String value) {
        if (value == null || value.isBlank()) return UNSPECIFIED;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "unspecified", "default", "none" -> UNSPECIFIED;
            case "neutral", "nonbinary", "non-binary" -> NEUTRAL;
            case "masculine", "male", "man" -> MASCULINE;
            case "feminine", "female", "woman" -> FEMININE;
            case "custom" -> CUSTOM;
            default -> throw new IllegalArgumentException(
                "Relationship terms must be unspecified, neutral, masculine, feminine, or custom."
            );
        };
    }

    public String displayName() {
        String lower = name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
