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
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.station.CommandDomain;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the wire form of one observer's whole Science picture — their disclosed contacts,
 * their own scan progress on each, and (when they hold one) their designated firing solution.
 */
class ScienceProjectionCodecTest {

    private final ScienceProjectionCodec codec = new ScienceProjectionCodec();

    private static ContactProjection basicContact(long token) {
        return new ContactProjection(
                new ContactToken(token),
                ContactState.TRACKED,
                ScanTier.BASIC,
                new Confidence(700),
                40,
                Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(new DisclosedField(
                        KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT)));
    }

    private static ScanProgressProjection progressOf(long token) {
        return new ScanProgressProjection(
                new ContactToken(token), ScanTier.BASIC, ScanTier.DEEP, 250, 3, 5);
    }

    private static TargetSolutionProjection solutionOf(long token) {
        return new TargetSolutionProjection(
                new ContactToken(token),
                ScanTier.DEEP,
                880,
                12,
                OptionalInt.of(2),
                Optional.of(SubsystemClass.WEAPON),
                false);
    }

    @Test
    @DisplayName("a report with contacts, progress, and a subsystem solution survives a round trip")
    void fullReportRoundTrips() {
        ScienceProjection report = new ScienceProjection(
                new KnowledgeProjection(7L, List.of(basicContact(1L), basicContact(2L))),
                List.of(progressOf(1L), progressOf(2L)),
                Optional.of(solutionOf(1L)));
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("an observer with no contacts and no designation still round trips")
    void emptyReportRoundTrips() {
        ScienceProjection report =
                new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty());
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("a whole-hull solution with no designated subsystem round trips")
    void wholeHullSolutionRoundTrips() {
        TargetSolutionProjection wholeHull = new TargetSolutionProjection(
                new ContactToken(9L), ScanTier.BASIC, 400, 5,
                OptionalInt.empty(), Optional.empty(), false);
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.of(wholeHull));
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("truncated, padded, and wrong-version payloads are refused, not guessed at")
    void framingIsStrict() {
        byte[] encoded = codec.encode(
                new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty()));

        byte[] truncated = new byte[encoded.length - 1];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(truncated));

        byte[] padded = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, padded, 0, encoded.length);
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(padded));

        byte[] wrongVersion = encoded.clone();
        wrongVersion[3] = (byte) (ScienceProjectionCodec.VERSION + 1);
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(wrongVersion));

        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(new byte[0]));
    }

    @Test
    @DisplayName("a payload claiming more progress entries than the cap is refused before it allocates")
    void progressCountIsBounded() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ScienceProjectionCodec.VERSION);
            byte[] emptyKnowledge = new ContactPayloadCodec().encode(KnowledgeProjection.empty());
            out.writeInt(emptyKnowledge.length);
            out.write(emptyKnowledge);
            out.writeInt(Integer.MAX_VALUE);
        }
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("a claimed knowledge-section length far beyond the cap is refused before it allocates")
    void knowledgeSectionLengthIsBounded() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ScienceProjectionCodec.VERSION);
            out.writeInt(Integer.MAX_VALUE);
        }
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("an unknown subsystem-class ordinal on a designated solution is refused")
    void unknownSubsystemClassOrdinalIsRefused() throws IOException {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.of(solutionOf(1L))));
        // Corrupt the trailing subsystem-class ordinal byte with an out-of-range value.
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 2] = (byte) 120;
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(corrupted));
    }

    @Test
    @DisplayName("an uncertainty band count too wide for its wire byte is refused rather than truncated")
    void anUncertaintyBandCountBeyondByteRangeIsRefused() {
        ScanProgressProjection tooWide = new ScanProgressProjection(
                new ContactToken(1L), ScanTier.BASIC, ScanTier.DEEP, 0, 0,
                ScienceProjectionCodec.MAXIMUM_UNCERTAINTY_BAND + 1);
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(tooWide), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> codec.encode(report));
    }

    @Test
    @DisplayName("a modest report stays well inside a single-tick network budget")
    void reportFitsAReasonableByteBudget() {
        byte[] encoded = codec.encode(new ScienceProjection(
                new KnowledgeProjection(1L, List.of(basicContact(1L))),
                List.of(progressOf(1L)),
                Optional.of(solutionOf(1L))));
        assertTrue(encoded.length <= 512,
                "one contact plus progress plus a solution encoded to " + encoded.length + " bytes");
    }
}
