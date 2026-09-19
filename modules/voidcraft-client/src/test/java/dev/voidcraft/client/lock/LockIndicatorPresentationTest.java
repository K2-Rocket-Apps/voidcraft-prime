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
import java.util.HashSet;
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

    @Test
    @DisplayName("every lock state has a presentation, and each state's key is its own")
    void everyStateHasADistinctPresentation() {
        Set<String> stateKeys = new HashSet<>();
        for (LockState state : LockState.values()) {
            LockCause cause = anyLegalCause(state);
            int quality = state.guiding() ? 700 : 0;
            Readout readout = read(row(state, cause, quality, 500, InterferenceBand.NONE));
            assertEquals(state, readout.state(), "the readout names the published state, not a guess");
            assertTrue(stateKeys.add(readout.stateKey()), "duplicate state key for " + state);
        }
        assertEquals(LockState.values().length, stateKeys.size());
    }

    @Test
    @DisplayName("every lock cause maps to a reason, from every state that can carry it")
    void everyCauseInEveryStateIsCovered() {
        for (LockState state : LockState.values()) {
            for (LockCause cause : LockCause.values()) {
                int quality = state.guiding() ? 700 : 0;
                Readout readout = read(row(state, cause, quality, 300, InterferenceBand.NONE));
                assertTrue(readout.causeKey().startsWith("voidcraft.lock.reason."),
                        state + "/" + cause + " has no reason key");
                assertEquals(cause, readout.committedCause());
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
        Readout neverClassified = read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE));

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
    @DisplayName("a lock that is not gaining an acquisition is never-classified only at zero progress")
    void neverClassifiedIsAnAcquisitionThatGainedNothing() {
        assertEquals(CauseKind.UNCLASSIFIED, read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE)).cause());
        assertEquals(CauseKind.CLEAN, read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 240, InterferenceBand.NONE)).cause(),
                "the same cause with progress gained is an acquisition going well");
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
        Readout weak = read(row(
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 0, InterferenceBand.NONE));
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
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.RETAINED));
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.SUSTAINED));
        assertFalse(LockIndicatorPresentation.isLossCause(LockCause.INTERFERENCE));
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
