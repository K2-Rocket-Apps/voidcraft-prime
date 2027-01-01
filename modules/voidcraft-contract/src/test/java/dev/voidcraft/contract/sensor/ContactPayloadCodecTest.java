package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContactPayloadCodecTest {

    private final ContactPayloadCodec codec = new ContactPayloadCodec();

    @Test
    void compactTacticalBandsFitWithoutReinterpretingAnyExistingRows() {
        var rows = List.of(new DisclosedField(KnowledgeField.SHIELD_ASPECT, new DisclosedValue.Bucket(5, 6)),
                new DisclosedField(KnowledgeField.HULL_POLARIZATION, new DisclosedValue.Bucket(1, 2)));
        var gunner = Set.of(CommandDomain.WEAPONS);
        var contact = new ContactProjection(new ContactToken(5), ContactState.TRACKED, ScanTier.DEEP,
                new Confidence(900), 1, Provenance.OWN_SENSORS, gunner, rows);
        var empty = new ContactProjection(contact.token(), contact.state(), contact.tier(), contact.confidence(),
                1, contact.provenance(), gunner, List.of());
        var report = new KnowledgeProjection(1, List.of(contact));
        byte[] payload = codec.encode(report);
        assertEquals(report, codec.decode(payload));
        assertEquals(6, payload.length - codec.encode(new KnowledgeProjection(1, List.of(empty))).length);
        payload[payload.length - 1] = 2;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(payload));
    }

    private static ContactProjection deepContact(long token) {
        return new ContactProjection(
                new ContactToken(token),
                ContactState.TRACKED,
                ScanTier.DEEP,
                new Confidence(880),
                12,
                Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(
                        new DisclosedField(KnowledgeField.PRESENCE,
                                DisclosedValue.Existence.PRESENT),
                        new DisclosedField(KnowledgeField.BEARING,
                                new DisclosedValue.Bucket(9, 16)),
                        new DisclosedField(KnowledgeField.ESTIMATED_POSITION,
                                new DisclosedValue.Vector(1200L, -400L, 900L, 1)),
                        new DisclosedField(KnowledgeField.SHIELD_FREQUENCY_EXACT,
                                new DisclosedValue.Exact(937L)),
                        new DisclosedField(KnowledgeField.SUBSYSTEM_CELLS,
                                new DisclosedValue.Vector(3L, 4L, 5L, 1))));
    }

    @Test
    @DisplayName("a projection survives a round trip byte for byte")
    void roundTrip() {
        KnowledgeProjection projection =
                new KnowledgeProjection(42L, List.of(deepContact(1L), deepContact(2L)));
        KnowledgeProjection decoded = codec.decode(codec.encode(projection));
        assertEquals(projection, decoded);
        assertEquals(2, decoded.contacts().size());
    }

    @Test
    @DisplayName("a delta survives a round trip, removals included")
    void deltaRoundTrip() {
        KnowledgeDelta delta = new KnowledgeDelta(
                4L, 9L, List.of(deepContact(1L)), List.of(new ContactToken(88L)));
        assertEquals(delta, codec.decodeDelta(codec.encodeDelta(delta)));
    }

    @Test
    @DisplayName("truncated, padded, and wrong-version payloads are refused, not guessed at")
    void framingIsStrict() {
        byte[] encoded = codec.encode(new KnowledgeProjection(1L, List.of(deepContact(1L))));
        byte[] truncated = new byte[encoded.length - 3];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(truncated));

        byte[] padded = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, padded, 0, encoded.length);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(padded));

        byte[] wrongVersion = encoded.clone();
        wrongVersion[3] = (byte) (ContactPayloadCodec.VERSION + 1);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(wrongVersion));

        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(new byte[0]));
    }

    @Test
    @DisplayName("a payload claiming more contacts than the cap is refused before it allocates")
    void countsAreBounded() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ContactPayloadCodec.VERSION);
            out.writeLong(1L);
            out.writeInt(Integer.MAX_VALUE);
        }
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("an unknown enum ordinal is refused rather than resolved to a neighbour")
    void ordinalsAreChecked() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ContactPayloadCodec.VERSION);
            out.writeLong(1L);
            out.writeInt(1);
            out.writeLong(5L);
            out.writeByte(120);
        }
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("a crafted payload that claims an exact value under a banded field is refused")
    void craftedLeakIsRefused() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ContactPayloadCodec.VERSION);
            out.writeLong(1L);
            out.writeInt(1);
            out.writeLong(5L);
            out.writeByte(ContactState.TRACKED.ordinal());
            out.writeByte(ScanTier.BETTER.ordinal());
            out.writeShort(1000);
            out.writeInt(0);
            out.writeByte(Provenance.OWN_SENSORS.ordinal());
            out.writeByte(1);
            out.writeByte(CommandDomain.SENSORS.ordinal());
            out.writeInt(1);
            out.writeByte(KnowledgeField.SHIELD_STRENGTH_BAND.ordinal());
            out.writeByte(2);
            out.writeLong(842L);
        }
        // The decoder rebuilds through ContactProjection, so the matrix refuses the crafted value
        // even though every byte of the frame is well formed.
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("a crafted payload that claims a deep field at a shallow tier is refused")
    void craftedTierClimbIsRefused() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ContactPayloadCodec.VERSION);
            out.writeLong(1L);
            out.writeInt(1);
            out.writeLong(5L);
            out.writeByte(ContactState.TRACKED.ordinal());
            out.writeByte(ScanTier.BASIC.ordinal());
            out.writeShort(1000);
            out.writeInt(0);
            out.writeByte(Provenance.OWN_SENSORS.ordinal());
            out.writeByte(1);
            out.writeByte(CommandDomain.SENSORS.ordinal());
            out.writeInt(1);
            out.writeByte(KnowledgeField.CARGO_MANIFEST.ordinal());
            out.writeByte(2);
            out.writeLong(99L);
        }
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("a deep contact's payload stays inside the deep per-contact byte budget")
    void deepContactFitsItsBudget() {
        byte[] encoded = codec.encode(new KnowledgeProjection(1L, List.of(deepContact(1L))));
        assertTrue(encoded.length <= 128,
                "a five-field deep contact encoded to " + encoded.length + " bytes");
    }
}
