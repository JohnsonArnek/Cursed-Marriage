package dev.cursedmarriage.model;

public enum RelationshipType {
    MARRIAGE("M"),
    ADOPTION("A");

    private final String wireCode;

    RelationshipType(String wireCode) {
        this.wireCode = wireCode;
    }

    public String wireCode() {
        return wireCode;
    }

    public static RelationshipType fromWireCode(String code) {
        return switch (code) {
            case "M" -> MARRIAGE;
            case "A" -> ADOPTION;
            default -> throw new IllegalArgumentException("Unknown relationship type: " + code);
        };
    }
}
