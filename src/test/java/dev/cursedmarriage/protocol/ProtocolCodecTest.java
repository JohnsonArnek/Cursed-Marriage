package dev.cursedmarriage.protocol;

import dev.cursedmarriage.model.RelationshipType;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolCodecTest {
    @Test
    void roundTripsInsideDecoratedPrivateMessage() {
        ProtocolMessage original = new ProtocolMessage(
            ProtocolAction.PROPOSE,
            RelationshipType.MARRIAGE,
            "0123456789abcdef0123456789abcdef",
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "Alice",
            UUID.fromString("22222222-2222-2222-2222-222222222222"),
            "Bob_2",
            1_700_000_000_000L
        );

        String rendered = "Alice whispers to you: " + ProtocolCodec.encode(original);

        assertEquals(original, ProtocolCodec.decodeFrom(rendered).orElseThrow());
    }

    @Test
    void ignoresMalformedMessages() {
        assertTrue(ProtocolCodec.decodeFrom("ordinary chat").isEmpty());
        assertTrue(ProtocolCodec.decodeFrom("[CMF2]|P|M|nope").isEmpty());
    }

    @Test
    void roundTripsUnilateralDivorce() {
        ProtocolMessage divorce = new ProtocolMessage(
            ProtocolAction.DIVORCE,
            RelationshipType.MARRIAGE,
            "0123456789abcdef0123456789abcdef",
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "Alice",
            UUID.fromString("22222222-2222-2222-2222-222222222222"),
            "Bob",
            1_700_000_000_000L
        );

        assertEquals(divorce, ProtocolCodec.decodeFrom(ProtocolCodec.encode(divorce)).orElseThrow());
    }
}
