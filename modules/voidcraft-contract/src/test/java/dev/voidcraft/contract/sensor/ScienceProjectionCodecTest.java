package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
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

    @Test
    void supplementaryTacticalAimCarriesOnlyTheObserversMapVersionWithinTheOldSize() {
        var choice = new dev.voidcraft.model.targeting.AimSpec.Salvo(dev.voidcraft.model.targeting.AimSpec.Salvo.SHIP);
        var target = new TargetSolutionProjection(new ContactToken(1), ScanTier.DEEP, 900, 5,
                OptionalInt.of(143), Optional.of(SubsystemClass.POWER_PLANT), false, choice, 1023);
        var report = new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.of(target),
                List.of(), InterferenceBand.NONE, Optional.empty());
        byte[] bytes = codec.encode(report);
        assertEquals(report, codec.decode(bytes));
        var legacy = new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.of(solutionOf(1)),
                List.of(), InterferenceBand.NONE, Optional.empty());
        assertEquals(codec.encode(legacy).length - 1, bytes.length);
        assertThrows(IllegalArgumentException.class, () -> new TargetSolutionProjection(
                target.contact(), ScanTier.DEEP, 900, 5, OptionalInt.of(14), target.subsystemClass(),
                false, choice, 1));
        assertThrows(IllegalArgumentException.class, () -> new TargetSolutionProjection(
                target.contact(), ScanTier.DEEP, 900, 5, target.subsystemIndex(), target.subsystemClass(),
                false, choice, 1024));
    }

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
                InterferenceBand.NONE,
                Optional.empty());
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
                InterferenceBand.MODERATE,
                Optional.empty());
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("an observer with no contacts and no designation still round trips")
    void emptyReportRoundTrips() {
        ScienceProjection report = empty();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    /** Plan 3.1: the console is told the aim it chose, so it can show it. */
    @Test
    @DisplayName("every aim a seat can choose survives a round trip")
    void everyAimRoundTrips() {
        for (dev.voidcraft.model.targeting.AimSpec aim : dev.voidcraft.model.targeting.AimSpec.examples()) {
            OptionalInt index = aim.legacyIndex();
            TargetSolutionProjection solution = new TargetSolutionProjection(
                    new ContactToken(9L), ScanTier.DEEP, 400, 5, index,
                    index.isPresent() ? Optional.of(SubsystemClass.WEAPON) : Optional.empty(), false, aim);
            ScienceProjection report = new ScienceProjection(
                    KnowledgeProjection.empty(), List.of(), Optional.of(solution), List.of(),
                    InterferenceBand.NONE, Optional.empty());
            assertEquals(report, codec.decode(codec.encode(report)), aim.toString());
        }
    }

    @Test
    @DisplayName("a solution built the old way aims at its subsystem, or the centre")
    void theOldShapeAimsAsBefore() {
        assertEquals(new dev.voidcraft.model.targeting.AimSpec.Subsystem(2), solutionOf(1L).aim());
        assertEquals(dev.voidcraft.model.targeting.AimSpec.centre(), new TargetSolutionProjection(
                new ContactToken(9L), ScanTier.BASIC, 400, 5, OptionalInt.empty(), Optional.empty(), false).aim());
    }

    @Test
    @DisplayName("a whole-hull solution with no designated subsystem round trips")
    void wholeHullSolutionRoundTrips() {
        TargetSolutionProjection wholeHull = new TargetSolutionProjection(
                new ContactToken(9L), ScanTier.BASIC, 400, 5,
                OptionalInt.empty(), Optional.empty(), false);
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.of(wholeHull), List.of(),
                InterferenceBand.NONE,
                Optional.empty());
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("a report carrying the point-defense array's per-mode counts survives a round trip")
    void pointDefenseSectionRoundTrips() {
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(1, 3, 2)));

        ScienceProjection decoded = codec.decode(codec.encode(report));

        assertEquals(report, decoded);
        assertEquals(new PointDefenseProjection(1, 3, 2), decoded.pointDefense().orElseThrow());
    }

    @Test
    @DisplayName("the widest counts the format allows survive a round trip as unsigned bytes")
    void theWidestPointDefenseCountsRoundTrip() {
        int widest = PointDefenseProjection.MAXIMUM_MOUNTS_PER_MODE;
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE,
                Optional.of(new PointDefenseProjection(widest, widest, widest)));

        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("the point-defense section costs one flag byte when absent and four when present")
    void pointDefenseSectionIsSmall() {
        byte[] absent = codec.encode(empty());
        byte[] present = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(0, 4, 0))));

        assertEquals(3, present.length - absent.length);
    }

    @Test
    @DisplayName("a version-3 payload is refused rather than read as a version-4 one with the aim missing")
    void aVersionThreePayloadIsRefused() {
        byte[] encoded = codec.encode(empty());
        byte[] versionTwo = encoded.clone();
        versionTwo[3] = 3;

        assertEquals(4, ScienceProjectionCodec.VERSION);
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(versionTwo));
    }

    @Test
    @DisplayName("a payload cut short inside the point-defense section is refused")
    void aTruncatedPointDefenseSectionIsRefused() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(1, 3, 2))));

        for (int cut = 1; cut <= 3; cut++) {
            byte[] truncated = new byte[encoded.length - cut];
            System.arraycopy(encoded, 0, truncated, 0, truncated.length);
            assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(truncated),
                    "a payload " + cut + " byte(s) short of its point-defense counts must be refused");
        }
    }

    @Test
    @DisplayName("bytes after the point-defense section are refused, not ignored")
    void trailingBytesAfterThePointDefenseSectionAreRefused() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(1, 3, 2))));
        byte[] padded = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, padded, 0, encoded.length);

        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(padded));
    }

    @Test
    @DisplayName("a crafted section claiming a point-defense array with no mounts is refused on decode")
    void aCraftedEmptyPointDefenseArrayIsRefused() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(1, 3, 2))));
        // The section is the last four bytes: the present flag, then off, auto and manual.
        byte[] crafted = encoded.clone();
        crafted[crafted.length - 3] = 0;
        crafted[crafted.length - 2] = 0;
        crafted[crafted.length - 1] = 0;

        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(crafted));
    }

    @Test
    @DisplayName("a count byte above 127 decodes as unsigned, never as a negative count")
    void countsAreReadAsUnsignedBytes() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(0, 1, 0))));
        byte[] crafted = encoded.clone();
        crafted[crafted.length - 2] = (byte) 200;

        ScienceProjection decoded = codec.decode(crafted);

        assertEquals(200, decoded.pointDefense().orElseThrow().auto());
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
                InterferenceBand.NONE,
                Optional.empty()));
        // The solution is no longer the last section: an empty lock count (four bytes), the suite
        // interference ordinal (one byte) and the absent point-defense flag (one byte) trail it, and
        // the solution's own last byte is its staleness flag. The subsystem-class ordinal is
        // therefore eight bytes from the end.
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 8] = (byte) 120;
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
                InterferenceBand.NONE,
                Optional.empty());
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
                InterferenceBand.LIGHT,
                Optional.empty()));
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
                InterferenceBand.NONE,
                Optional.empty()));
    }

    @Test
    @DisplayName("an unknown lock-state, lock-cause, or interference ordinal is refused")
    void unknownLockOrdinalsAreRefused() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(lockOf(1L, LockState.LOCKED, 820)), InterferenceBand.LIGHT,
                Optional.empty()));
        // One lock, written as contact (8), state (1), cause (1), quality (2), progress (2), and
        // its own band (1), with the suite band's single ordinal byte and the absent point-defense
        // flag trailing the section.
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 9, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 8, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 3, 120)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(corruptedAt(encoded, encoded.length - 2, 120)));
    }

    @Test
    @DisplayName("a lock whose delivered quality contradicts its state is refused on decode too")
    void aDecodedLockIsRevalidated() {
        byte[] encoded = codec.encode(new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(lockOf(1L, LockState.ACQUIRING, 0)), InterferenceBand.NONE,
                Optional.empty()));
        // The delivered-quality short starts seven bytes from the end: progress (2) and the lock's
        // own band (1) follow it, then the suite band (1) and the absent point-defense flag (1). A
        // crafted non-zero value on a state that cannot guide must be refused by LockProjection
        // rather than accepted here.
        byte[] crafted = encoded.clone();
        crafted[crafted.length - 7] = (byte) 0x02;
        crafted[crafted.length - 6] = (byte) 0x30;
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(crafted));
    }

    private static byte[] corruptedAt(byte[] encoded, int index, int value) {
        byte[] corrupted = encoded.clone();
        corrupted[index] = (byte) value;
        return corrupted;
    }
}
