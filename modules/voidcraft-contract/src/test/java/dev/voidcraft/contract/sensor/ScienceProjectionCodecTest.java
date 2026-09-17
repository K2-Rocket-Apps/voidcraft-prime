package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the wire form of one observer's whole Science picture — their disclosed contacts,
 * their own scan progress on each, and (when they hold one) their designated firing solution.
 *
 * <p>Issue #36 adds two sections to the same report and bumps the version for them: the observer's
 * own locks, and the one honest self-observation a jammed crew is owed about their own suite.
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

    private static LockProjection lockOf(long token, LockState state, int delivered) {
        return new LockProjection(
                new ContactToken(token), state, LockCause.SUSTAINED, delivered, 1000,
                InterferenceBand.LIGHT);
    }

    private static ScienceProjection empty() {
        return new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE);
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
                Optional.of(solutionOf(1L)),
                List.of(lockOf(1L, LockState.LOCKED, 820), lockOf(2L, LockState.BROKEN, 0)),
                InterferenceBand.MODERATE);
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("an observer with no contacts and no designation still round trips")
    void emptyReportRoundTrips() {
        ScienceProjection report = empty();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("a whole-hull solution with no designated subsystem round trips")
    void wholeHullSolutionRoundTrips() {
        TargetSolutionProjection wholeHull = new TargetSolutionProjection(
                new ContactToken(9L), ScanTier.BASIC, 400, 5,
                OptionalInt.empty(), Optional.empty(), false);
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.of(wholeHull), List.of(),
                InterferenceBand.NONE);
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("truncated, padded, and wrong-version payloads are refused, not guessed at")
    void framingIsStrict() {
        byte[] encoded = codec.encode(empty());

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
                KnowledgeProjection.empty(), List.of(), Optional.of(solutionOf(1L)), List.of(),
                InterferenceBand.NONE));
        // The solution is no longer the last section: an empty lock count (four bytes) and the
        // suite interference ordinal (one byte) trail it, and the solution's own last byte is its
        // staleness flag. The subsystem-class ordinal is therefore seven bytes from the end.
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 7] = (byte) 120;
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(corrupted));
    }

    @Test
    @DisplayName("an uncertainty band count too wide for its wire byte is refused rather than truncated")
    void anUncertaintyBandCountBeyondByteRangeIsRefused() {
        ScanProgressProjection tooWide = new ScanProgressProjection(
                new ContactToken(1L), ScanTier.BASIC, ScanTier.DEEP, 0, 0,
                ScienceProjectionCodec.MAXIMUM_UNCERTAINTY_BAND + 1);
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(tooWide), Optional.empty(), List.of(),
                InterferenceBand.NONE);
        assertThrows(IllegalArgumentException.class, () -> codec.encode(report));
    }

    @Test
    @DisplayName("a modest report stays well inside a single-tick network budget")
    void reportFitsAReasonableByteBudget() {
        byte[] encoded = codec.encode(new ScienceProjection(
                new KnowledgeProjection(1L, List.of(basicContact(1L))),
                List.of(progressOf(1L)),
                Optional.of(solutionOf(1L)),
                List.of(lockOf(1L, LockState.LOCKED, 820)),
                InterferenceBand.LIGHT));
        assertTrue(encoded.length <= 512,
                "one contact plus progress, a solution, and a lock encoded to " + encoded.length
                        + " bytes");
    }

    @Test
    @DisplayName("a payload claiming more locks than the cap is refused before it allocates")
    void lockCountIsBounded() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(ScienceProjectionCodec.VERSION);
            byte[] emptyKnowledge = new ContactPayloadCodec().encode(KnowledgeProjection.empty());
            out.writeInt(emptyKnowledge.length);
            out.write(emptyKnowledge);
            out.writeInt(0);
            out.writeBoolean(false);
            out.writeInt(Integer.MAX_VALUE);
        }
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(bytes.toByteArray()));
    }

    @Test
    @DisplayName("more locks than the format carries are refused by the report, not truncated")
    void moreLocksThanTheCapAreRefused() {
        List<LockProjection> tooMany = new ArrayList<>();
        for (int index = 0; index <= LockProjection.MAXIMUM_PER_OBSERVER; index++) {
            tooMany.add(lockOf(index + 1L, LockState.LOCKED, 500));
        }
        assertThrows(IllegalArgumentException.class, () -> new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), tooMany,
                InterferenceBand.NONE));
    }

    @Test
    @DisplayName("an unknown lock-state, lock-cause, or interference ordinal is refused")
    void unknownLockOrdinalsAreRefused() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(lockOf(1L, LockState.LOCKED, 820)), InterferenceBand.LIGHT));
        // One lock, written as contact (8), state (1), cause (1), quality (2), progress (2), and
        // its own band (1), with the suite band's single ordinal byte trailing the section.
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 8, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 7, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 2, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 1, 120)));
    }

    @Test
    @DisplayName("a lock whose delivered quality contradicts its state is refused on decode too")
    void aDecodedLockIsRevalidated() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(lockOf(1L, LockState.ACQUIRING, 0)), InterferenceBand.NONE));
        // The delivered-quality short sits five bytes from the end: progress (2) and the lock's
        // own band (1) follow it, then the suite band (1). A crafted non-zero value on a state
        // that cannot guide must be refused by LockProjection rather than accepted here.
        byte[] crafted = encoded.clone();
        crafted[crafted.length - 6] = (byte) 0x02;
        crafted[crafted.length - 5] = (byte) 0x30;
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(crafted));
    }

    private static byte[] corruptedAt(byte[] encoded, int index, int value) {
        byte[] corrupted = encoded.clone();
        corrupted[index] = (byte) value;
        return corrupted;
    }
}
