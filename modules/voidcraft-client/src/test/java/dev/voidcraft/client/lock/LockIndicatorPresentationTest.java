package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lock.LockIndicatorPresentation.CauseKind;
import dev.voidcraft.client.lock.LockIndicatorPresentation.QualityBand;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockLifecycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: the pure derivation from one published lock row to what a Tactical operator is shown.
 *
 * <p>The row is the whole input. Nothing here guesses a state, so every test states the published
 * values and asserts what a crew reads from them.
 */
class LockIndicatorPresentationTest {

    private static final ContactToken CONTACT = new ContactToken(7L);

    private static LockRow row(
            LockState state, LockCause cause, int quality, int progress, InterferenceBand jam) {
        return new LockRow(CONTACT, state, cause, quality, progress, jam);
    }

    private static Readout read(LockRow row) {
        return LockIndicatorPresentation.readoutOf(row, Optional.empty());
    }

    private static Readout readTier(LockRow row, ScanTier tier) {
        return LockIndicatorPresentation.readoutOf(row, Optional.empty(), Optional.of(tier));
    }

    /** What each lock state reads as when its cause is unremarkable: tone, arc, and quality meter. */
    private record StateLook(Tone tone, boolean progressVisible, boolean qualityVisible) {
    }

    @Test
    @DisplayName("every lock state reads as what the issue says it should, and no two share a look and a word")
    void everyStateHasItsOwnPresentation() {
        Map<LockState, StateLook> expected = new EnumMap<>(LockState.class);
        expected.put(LockState.UNLOCKED, new StateLook(Tone.IDLE, false, false));
        expected.put(LockState.ACQUIRING, new StateLook(Tone.PROGRESS, true, false));
        expected.put(LockState.LOCKED, new StateLook(Tone.GOOD, false, true));
        expected.put(LockState.DEGRADED, new StateLook(Tone.WARNING, false, true));
        expected.put(LockState.BROKEN, new StateLook(Tone.CRITICAL, false, false));
        expected.put(LockState.RELEASED, new StateLook(Tone.IDLE, false, false));
        assertEquals(LockState.values().length, expected.size(), "the table must cover every state");

        Set<String> lookAndWord = new HashSet<>();
        for (LockState state : LockState.values()) {
            // BROKEN's look now depends on its cause too (Issue #182's UNDESIGNATED reads as IDLE,
            // not CRITICAL — see undesignatedReadsApartFromASignalLoss), so a genuine loss is named
            // explicitly here rather than picked arbitrarily by anyLegalCause.
            LockCause cause = state == LockState.ACQUIRING ? LockCause.PROGRESS
                    : state == LockState.BROKEN ? LockCause.SIGNAL_LOST
                    : anyLegalCause(state);
            int quality = state.guiding() ? 700 : 0;
            Readout readout = read(row(state, cause, quality, 300, InterferenceBand.NONE));

            assertEquals(state, readout.state(), "the readout names the published state, not a guess");
            StateLook look = expected.get(state);
            assertEquals(look.tone(), readout.tone(), state + " tone");
            assertEquals(look.progressVisible(), readout.progressVisible(), state + " arc");
            assertEquals(look.qualityVisible(), readout.qualityVisible(), state + " meter");
            assertTrue(lookAndWord.add(readout.stateKey() + "/" + readout.tone()),
                    state + " must not share a word and a look with another state");
        }
    }

    @Test
    @DisplayName("every committed cause reads as the reason a crew acts on")
    void everyCauseMapsToItsReason() {
        Map<LockCause, CauseKind> expected = new EnumMap<>(LockCause.class);
        expected.put(LockCause.DESIGNATED, CauseKind.CLEAN);
        expected.put(LockCause.PROGRESS, CauseKind.CLEAN);
        expected.put(LockCause.ACQUIRED, CauseKind.CLEAN);
        expected.put(LockCause.SUSTAINED, CauseKind.CLEAN);
        expected.put(LockCause.QUALITY_RECOVERED, CauseKind.CLEAN);
        expected.put(LockCause.REACQUIRED, CauseKind.CLEAN);
        expected.put(LockCause.QUALITY_FELL, CauseKind.WEAKENING);
        expected.put(LockCause.INTERFERENCE, CauseKind.JAMMED);
        expected.put(LockCause.SIGNAL_LOST, CauseKind.CONTACT_LOST);
        expected.put(LockCause.KNOWLEDGE_LOST, CauseKind.CONTACT_LOST);
        expected.put(LockCause.UNDESIGNATED, CauseKind.UNDESIGNATED);
        expected.put(LockCause.GRACE_EXPIRED, CauseKind.GRACE_EXPIRED);
        expected.put(LockCause.RETAINED, CauseKind.RETAINED);
        expected.put(LockCause.EXPIRED, CauseKind.RELEASED);
        expected.put(LockCause.TARGET_GONE, CauseKind.RELEASED);
        expected.put(LockCause.RELEASED_BY_CREW, CauseKind.RELEASED);
        expected.put(LockCause.OBSERVER_RETIRED, CauseKind.RELEASED);
        assertEquals(LockCause.values().length, expected.size(), "the table must cover every cause");

        for (LockState state : LockState.values()) {
            for (LockCause cause : LockCause.values()) {
                int quality = state.guiding() ? 700 : 0;
                // Progress above zero, so PROGRESS is an acquisition that gained rather than one that did not.
                Readout readout = read(row(state, cause, quality, 300, InterferenceBand.NONE));
                assertEquals(expected.get(cause), readout.cause(), state + "/" + cause);
                assertEquals(cause, readout.committedCause());
                assertTrue(readout.causeKey().startsWith("voidcraft.lock.reason."));
            }
        }
    }

    @Test
    @DisplayName("jammed, contact lost, and never classified are three different readouts")
    void jammedLostAndNeverClassifiedAreDistinguishable() {
        Readout jammed = read(row(
                LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000, InterferenceBand.SEVERE));
        Readout lost = read(row(
                LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE));
        Readout neverClassified = readTier(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE), ScanTier.BASIC);

        assertEquals(CauseKind.JAMMED, jammed.cause());
        assertEquals(CauseKind.CONTACT_LOST, lost.cause());
        assertEquals(CauseKind.UNCLASSIFIED, neverClassified.cause());
        assertEquals(3, Set.of(jammed.causeKey(), lost.causeKey(), neverClassified.causeKey()).size(),
                "three explanations, three distinct strings");
        assertNotEquals(lost.tone(), jammed.tone(), "losing the lock is louder than being jammed");
        assertNotEquals(lost.tone(), neverClassified.tone());
        assertTrue(jammed.jamVisible(), "being jammed also shows how hard");
        assertFalse(neverClassified.jamVisible(), "and a weak track is not blamed on a jammer");
    }

    @Test
    @DisplayName("an acquisition that gained nothing on an unclassified contact is never-classified")
    void neverClassifiedNeedsAnUnclassifiedContact() {
        LockRow gainedNothing = row(LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE);
        assertEquals(CauseKind.UNCLASSIFIED, readTier(gainedNothing, ScanTier.NONE).cause());
        assertEquals(CauseKind.UNCLASSIFIED, readTier(gainedNothing, ScanTier.BASIC).cause());
        assertEquals(CauseKind.CLEAN, readTier(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 240, InterferenceBand.NONE), ScanTier.BASIC).cause(),
                "the same contact with progress gained is an acquisition going well");
    }

    @Test
    @DisplayName("a classified contact whose track is weak is a weak track, and is never told to classify it")
    void aClassifiedContactIsNeverToldToClassifyIt() {
        // Reachable: a lock breaks, reacquires at the hold threshold with progress in hand, and then
        // quality between hold and acquire decays that progress to zero. The contact is well known.
        LockRow gainedNothing = row(LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE);
        assertEquals(CauseKind.WEAK_TRACK, readTier(gainedNothing, ScanTier.BETTER).cause());
        assertEquals(CauseKind.WEAK_TRACK, readTier(gainedNothing, ScanTier.DEEP).cause());
        assertNotEquals(read(row(LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE)).causeKey(),
                readTier(gainedNothing, ScanTier.BASIC).causeKey(), "the two readings are told apart");
    }

    @Test
    @DisplayName("with the contact's tier unknown the reading is the honest one, a weak track")
    void anUnknownTierMakesNoClaimAboutClassification() {
        assertEquals(CauseKind.WEAK_TRACK, read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE)).cause());
    }

    @Test
    @DisplayName("the contact's tier changes no cause but the one that depends on it")
    void tierOnlyMattersForAnAcquisitionThatGainedNothing() {
        for (ScanTier tier : ScanTier.values()) {
            assertEquals(CauseKind.JAMMED, readTier(row(
                    LockState.ACQUIRING, LockCause.INTERFERENCE, 0, 0, InterferenceBand.LIGHT), tier).cause());
            assertEquals(CauseKind.CONTACT_LOST, readTier(row(
                    LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE), tier).cause());
            assertEquals(CauseKind.CLEAN, readTier(row(
                    LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE), tier).cause());
        }
    }

    @Test
    @DisplayName("an acquisition that is gaining progress is clean, so the cause line stays quiet")
    void anAdvancingAcquisitionIsClean() {
        Readout advancing = read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 340, InterferenceBand.NONE));
        assertEquals(CauseKind.CLEAN, advancing.cause());
        assertFalse(advancing.causeVisible());
        assertTrue(advancing.progressVisible());
        assertEquals(340, advancing.progressPermille());
    }

    @Test
    @DisplayName("a jammed acquisition and a plainly weak one are told apart")
    void aJammedAcquisitionIsNotAWeakOne() {
        Readout jammed = read(row(
                LockState.ACQUIRING, LockCause.INTERFERENCE, 0, 0, InterferenceBand.MODERATE));
        Readout weak = readTier(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE), ScanTier.BASIC);
        assertEquals(CauseKind.JAMMED, jammed.cause());
        assertEquals(CauseKind.UNCLASSIFIED, weak.cause());
        assertTrue(jammed.causeVisible());
        assertTrue(weak.causeVisible());
    }

    @Test
    @DisplayName("the interference band is shown whenever it is not NONE, whatever the cause says")
    void theJamMarkerFollowsTheBandNotTheCause() {
        Readout quiet = read(row(
                LockState.LOCKED, LockCause.SUSTAINED, 900, 1000, InterferenceBand.NONE));
        Readout present = read(row(
                LockState.LOCKED, LockCause.SUSTAINED, 900, 1000, InterferenceBand.LIGHT));
        assertFalse(quiet.jamVisible());
        assertTrue(present.jamVisible(), "jamming that is not yet decisive is still being felt");
        assertEquals(InterferenceBand.LIGHT, present.jamming());
        assertEquals(CauseKind.CLEAN, present.cause(), "but it is not the reason anything happened");
        assertNotEquals(quiet.jamKey(), present.jamKey());
    }

    @Test
    @DisplayName("each interference band has its own key")
    void eachBandHasItsOwnKey() {
        Set<String> keys = new HashSet<>();
        for (InterferenceBand band : InterferenceBand.values()) {
            keys.add(read(row(LockState.LOCKED, LockCause.SUSTAINED, 900, 1000, band)).jamKey());
        }
        assertEquals(InterferenceBand.values().length, keys.size());
    }

    @Test
    @DisplayName("a held lock's quality is visible and low and high read as different bands")
    void qualityBandsSeparateLowFromHigh() {
        Readout low = read(row(LockState.LOCKED, LockCause.SUSTAINED, 300, 1000, InterferenceBand.NONE));
        Readout mid = read(row(LockState.LOCKED, LockCause.SUSTAINED, 600, 1000, InterferenceBand.NONE));
        Readout high = read(row(LockState.LOCKED, LockCause.SUSTAINED, 950, 1000, InterferenceBand.NONE));

        assertEquals(QualityBand.LOW, low.qualityBand());
        assertEquals(QualityBand.MEDIUM, mid.qualityBand());
        assertEquals(QualityBand.HIGH, high.qualityBand());
        assertTrue(low.qualityVisible() && mid.qualityVisible() && high.qualityVisible());
        assertEquals(30, low.qualityPercent(), "the text is the published value, in whole percent");
        assertEquals(95, high.qualityPercent());
        assertEquals(3, Set.of(low.qualityKey(), mid.qualityKey(), high.qualityKey()).size());
    }

    @Test
    @DisplayName("quality band edges sit on the published step so a value never straddles two bands")
    void qualityBandEdgesFollowThePublishedStep() {
        assertEquals(QualityBand.LOW, LockIndicatorPresentation.bandOf(399));
        assertEquals(QualityBand.MEDIUM, LockIndicatorPresentation.bandOf(400));
        assertEquals(QualityBand.MEDIUM, LockIndicatorPresentation.bandOf(699));
        assertEquals(QualityBand.HIGH, LockIndicatorPresentation.bandOf(700));
        assertEquals(QualityBand.HIGH, LockIndicatorPresentation.bandOf(1000));
        assertEquals(QualityBand.NONE, LockIndicatorPresentation.bandOf(0));
    }

    @Test
    @DisplayName("a lock that is not guiding shows no quality, because it delivers none")
    void aNonGuidingLockShowsNoQuality() {
        for (LockState state : LockState.values()) {
            if (state.guiding()) {
                continue;
            }
            Readout readout = read(row(state, anyLegalCause(state), 0, 400, InterferenceBand.NONE));
            assertFalse(readout.qualityVisible(), state + " must not claim a quality");
            assertEquals(QualityBand.NONE, readout.qualityBand());
        }
    }

    @Test
    @DisplayName("only an acquisition shows a progress arc")
    void onlyAnAcquisitionShowsProgress() {
        for (LockState state : LockState.values()) {
            Readout readout = read(row(
                    state, anyLegalCause(state), state.guiding() ? 700 : 0, 500, InterferenceBand.NONE));
            assertEquals(state == LockState.ACQUIRING, readout.progressVisible(), state.name());
        }
    }

    @Test
    @DisplayName("a lost lock is critical, a degraded one a warning, and a held one good")
    void toneFollowsTheState() {
        assertEquals(Tone.IDLE, read(row(
                LockState.UNLOCKED, LockCause.DESIGNATED, 0, 0, InterferenceBand.NONE)).tone());
        assertEquals(Tone.PROGRESS, read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 300, InterferenceBand.NONE)).tone());
        assertEquals(Tone.GOOD, read(row(
                LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE)).tone());
        assertEquals(Tone.WARNING, read(row(
                LockState.DEGRADED, LockCause.QUALITY_FELL, 400, 1000, InterferenceBand.NONE)).tone());
        assertEquals(Tone.CRITICAL, read(row(
                LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE)).tone());
        assertEquals(Tone.IDLE, read(row(
                LockState.RELEASED, LockCause.RELEASED_BY_CREW, 0, 0, InterferenceBand.NONE)).tone());
    }

    @Test
    @DisplayName("a weak acquisition warns rather than reading as steady progress")
    void aStalledAcquisitionWarns() {
        assertEquals(Tone.WARNING, read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE)).tone());
        assertEquals(Tone.WARNING, read(row(
                LockState.ACQUIRING, LockCause.INTERFERENCE, 0, 200, InterferenceBand.LIGHT)).tone());
    }

    @Test
    @DisplayName("a lock held clean shows no cause line, and any other held lock explains itself")
    void causeIsShownWheneverTheLockIsNotClean() {
        assertFalse(read(row(
                LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE)).causeVisible());
        assertFalse(read(row(
                LockState.LOCKED, LockCause.ACQUIRED, 800, 1000, InterferenceBand.NONE)).causeVisible());
        assertTrue(read(row(
                LockState.DEGRADED, LockCause.QUALITY_FELL, 400, 1000, InterferenceBand.NONE)).causeVisible());
        assertTrue(read(row(
                LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE)).causeVisible());
    }

    @Test
    @DisplayName("after the tick a lock breaks the wire cause is only RETAINED, so the loss reason is kept")
    void aRememberedLossReasonOutlivesTheRetainedCause() {
        LockRow retained = row(LockState.BROKEN, LockCause.RETAINED, 0, 0, InterferenceBand.NONE);

        Readout remembered = LockIndicatorPresentation.readoutOf(retained, Optional.of(LockCause.SIGNAL_LOST));
        Readout unknown = read(retained);

        assertEquals(CauseKind.CONTACT_LOST, remembered.cause());
        assertEquals(CauseKind.RETAINED, unknown.cause(),
                "a client that never saw the break must not invent a reason for it");
        assertNotEquals(remembered.causeKey(), unknown.causeKey());
    }

    @Test
    @DisplayName("a remembered reason never overrides a fresh committed cause")
    void aFreshCauseWinsOverAMemory() {
        Readout readout = LockIndicatorPresentation.readoutOf(
                row(LockState.BROKEN, LockCause.EXPIRED, 0, 0, InterferenceBand.NONE),
                Optional.of(LockCause.SIGNAL_LOST));
        assertEquals(CauseKind.RELEASED, readout.cause());
    }

    @Test
    @DisplayName("the reason a lock stopped is one of the causes that can end one, and only those are kept")
    void onlyLossCausesAreWorthRemembering() {
        assertTrue(LockIndicatorPresentation.isLossCause(LockCause.SIGNAL_LOST));
        assertTrue(LockIndicatorPresentation.isLossCause(LockCause.KNOWLEDGE_LOST));
        assertTrue(LockIndicatorPresentation.isLossCause(LockCause.GRACE_EXPIRED));
        assertTrue(LockIndicatorPresentation.isLossCause(LockCause.UNDESIGNATED));
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.RETAINED));
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.SUSTAINED));
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.INTERFERENCE));
    }

    @Test
    @DisplayName("Issue #182: a deliberate release reads apart from a real signal loss")
    void undesignatedReadsApartFromASignalLoss() {
        Readout deliberate = read(row(
                LockState.BROKEN, LockCause.UNDESIGNATED, 0, 0, InterferenceBand.NONE));
        Readout lost = read(row(
                LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE));

        assertEquals(CauseKind.UNDESIGNATED, deliberate.cause());
        assertNotEquals(CauseKind.CONTACT_LOST, deliberate.cause());
        assertNotEquals(deliberate.causeKey(), lost.causeKey());
        assertEquals(Tone.IDLE, deliberate.tone(), "a deliberate release must not read as critical");
        assertEquals(Tone.CRITICAL, lost.tone());
        assertNotEquals(deliberate.tone(), lost.tone());

        // Remembered through the RETAINED tick the same way, and still told apart.
        LockRow retained = row(LockState.BROKEN, LockCause.RETAINED, 0, 0, InterferenceBand.NONE);
        Readout rememberedRelease = LockIndicatorPresentation.readoutOf(
                retained, Optional.of(LockCause.UNDESIGNATED));
        Readout rememberedLoss = LockIndicatorPresentation.readoutOf(
                retained, Optional.of(LockCause.SIGNAL_LOST));
        assertEquals(CauseKind.UNDESIGNATED, rememberedRelease.cause());
        assertEquals(CauseKind.CONTACT_LOST, rememberedLoss.cause());
    }

    @Test
    @DisplayName("the readout shows the published state even when a client-side guess would disagree")
    void thePublishedStateWinsOverAGuess() {
        // A guess from the numbers alone says these are locked, unlocked, and held. The server said
        // otherwise, and the server is the only authority on a lock.
        Readout fullProgressButStillAcquiring = read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 1000, InterferenceBand.NONE));
        Readout highQualityButDegraded = read(row(
                LockState.DEGRADED, LockCause.QUALITY_FELL, 900, 1000, InterferenceBand.NONE));
        Readout lowQualityButLocked = read(row(
                LockState.LOCKED, LockCause.SUSTAINED, 100, 1000, InterferenceBand.NONE));

        assertEquals(LockState.ACQUIRING, fullProgressButStillAcquiring.state());
        assertEquals(1000, fullProgressButStillAcquiring.progressPermille());
        assertEquals(LockState.DEGRADED, highQualityButDegraded.state());
        assertEquals(Tone.WARNING, highQualityButDegraded.tone());
        assertEquals(LockState.LOCKED, lowQualityButLocked.state());
        assertEquals(QualityBand.LOW, lowQualityButLocked.qualityBand());
        assertEquals(Tone.GOOD, lowQualityButLocked.tone(), "the state, not the quality, sets the tone");
    }

    /** Any cause the lifecycle allows into or within this state, so a row is one the server could send. */
    private static LockCause anyLegalCause(LockState state) {
        for (LockState from : LockState.values()) {
            for (var entry : LockLifecycle.transitionsFrom(from).entrySet()) {
                if (entry.getValue() == state) {
                    return entry.getKey();
                }
            }
        }
        return LockCause.DESIGNATED;
    }
}
