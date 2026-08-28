package dev.cursedmarriage.protocol;

import dev.cursedmarriage.model.RelationshipType;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ProtocolCodec {
    public static final String MARKER = "[CMF1]";

    private static final Pattern PAYLOAD = Pattern.compile(
        "\\[CMF1]\\|([PCRDO])\\|([MA])\\|([0-9a-fA-F]{32})\\|([0-9a-fA-F]{32})\\|"
            + "([A-Za-z0-9_]{1,16})\\|([0-9a-fA-F]{32})\\|([A-Za-z0-9_]{1,16})\\|(\\d{1,19})"
    );

    private ProtocolCodec() {
    }

    public static String encode(ProtocolMessage message) {
        validate(message);
        return String.join("|",
            MARKER,
            message.action().wireCode(),
            message.type().wireCode(),
            message.id().toLowerCase(Locale.ROOT),
            compact(message.initiatorUuid()),
            message.initiatorName(),
            compact(message.targetUuid()),
            message.targetName(),
            Long.toString(message.createdAt())
        );
    }

    public static Optional<ProtocolMessage> decodeFrom(String renderedMessage) {
        if (renderedMessage == null || !renderedMessage.contains(MARKER)) return Optional.empty();
        Matcher matcher = PAYLOAD.matcher(renderedMessage);
        if (!matcher.find()) return Optional.empty();

        try {
            return Optional.of(new ProtocolMessage(
                ProtocolAction.fromWireCode(matcher.group(1)),
                RelationshipType.fromWireCode(matcher.group(2)),
                matcher.group(3).toLowerCase(Locale.ROOT),
                expandUuid(matcher.group(4)),
                matcher.group(5),
                expandUuid(matcher.group(6)),
                matcher.group(7),
                Long.parseLong(matcher.group(8))
            ));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    public static String randomId() {
        return compact(UUID.randomUUID());
    }

    private static void validate(ProtocolMessage message) {
        if (message == null || message.action() == null || message.type() == null
            || message.initiatorUuid() == null || message.targetUuid() == null
            || message.id() == null || !message.id().matches("[0-9a-fA-F]{32}")
            || !validName(message.initiatorName()) || !validName(message.targetName())
            || message.createdAt() < 0) {
            throw new IllegalArgumentException("Protocol message contains invalid fields");
        }
    }

    private static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,16}");
    }

    private static String compact(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    private static UUID expandUuid(String compact) {
        return UUID.fromString(compact.substring(0, 8) + "-" + compact.substring(8, 12) + "-"
            + compact.substring(12, 16) + "-" + compact.substring(16, 20) + "-" + compact.substring(20));
    }
}
