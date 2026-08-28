package dev.cursedmarriage.protocol;

public enum ProtocolAction {
    PROPOSE("P"),
    CONFIRM("C"),
    REJECT("R"),
    DIVORCE("D"),
    DISOWN("O");

    private final String wireCode;

    ProtocolAction(String wireCode) {
        this.wireCode = wireCode;
    }

    public String wireCode() {
        return wireCode;
    }

    public static ProtocolAction fromWireCode(String code) {
        return switch (code) {
            case "P" -> PROPOSE;
            case "C" -> CONFIRM;
            case "R" -> REJECT;
            case "D" -> DIVORCE;
            case "O" -> DISOWN;
            default -> throw new IllegalArgumentException("Unknown protocol action: " + code);
        };
    }
}
