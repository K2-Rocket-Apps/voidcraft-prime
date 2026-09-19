package dev.voidcraft.adapter.fabric.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockCue;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockIndicatorPresentation.CauseKind;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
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
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: a Science report reaching the client reaches the lock tracker, and the audio hook
 * hears about it.
 *
 * <p>The tracker's own behaviour is proved in {@code LockTrackerTest}. This proves the wiring
 * around it — that a report accepted here is the same report the indicator draws, that the hook is
 * live, and that the per-tick advance cannot move a lock.
 */
class ScienceClientStateLocksTest {

    private static final ContactToken CONTACT = new ContactToken(5L);
    private static final AccessibilityConfig MOTION = AccessibilityConfig.defaults();

    private final List<LockCue> heard = new ArrayList<>();

    @BeforeEach
    void freshState() {
        ScienceClientState.reset();
        heard.clear();
        ScienceClientState.setLockCueSink((cue, contact) -> heard.add(cue));
    }

    @AfterEach
    void restoreTheDefaultSink() {
        ScienceClientState.setLockCueSink(LockCueSink.NONE);
        ScienceClientState.reset();
    }

    private static ScienceProjection report(LockState state, LockCause cause, int quality, int progress) {
        return new ScienceProjection(
                KnowledgeProjection.empty(),
                List.of(),
                Optional.empty(),
                List.of(new LockProjection(CONTACT, state, cause, quality, progress, InterferenceBand.NONE)),
                InterferenceBand.NONE,
                Optional.empty());
    }

    @Test
    @DisplayName("a report's locks reach the tracker the indicator draws from")
    void aReportFeedsTheTracker() {
        ScienceClientState.accept(report(LockState.ACQUIRING, LockCause.PROGRESS, 0, 340));

        assertEquals(1, ScienceClientState.locks().size());
        assertEquals(LockState.ACQUIRING, ScienceClientState.locks().track(0).readout().state());
        assertEquals(340, ScienceClientState.locks().track(0).readout().progressPermille());
    }

    private static ScienceProjection reportWithContact(ScanTier tier, LockState state, LockCause cause, int progress) {
        ContactProjection contact = new ContactProjection(
                CONTACT, ContactState.TRACKED, tier, new Confidence(700), 10, Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT)));
        return new ScienceProjection(
                new KnowledgeProjection(1L, List.of(contact)),
                List.of(),
                Optional.empty(),
                List.of(new LockProjection(CONTACT, state, cause, 0, progress, InterferenceBand.NONE)),
                InterferenceBand.NONE,
                Optional.empty());
    }

    @Test
    @DisplayName("the contact's own tier in the same report decides whether a stalled acquisition asks to classify it")
    void theContactTierReachesTheTracker() {
        ScienceClientState.accept(reportWithContact(ScanTier.BASIC, LockState.ACQUIRING, LockCause.PROGRESS, 0));
        assertEquals(CauseKind.UNCLASSIFIED, ScienceClientState.locks().track(0).readout().cause());

        ScienceClientState.accept(reportWithContact(ScanTier.DEEP, LockState.ACQUIRING, LockCause.PROGRESS, 0));
        assertEquals(CauseKind.WEAK_TRACK, ScienceClientState.locks().track(0).readout().cause());
    }

    @Test
    @DisplayName("a lock whose contact is not in the report makes no claim about classification")
    void aLockWithNoKnownContactMakesNoClaim() {
        ScienceClientState.accept(report(LockState.ACQUIRING, LockCause.PROGRESS, 0, 0));
        assertEquals(CauseKind.WEAK_TRACK, ScienceClientState.locks().track(0).readout().cause());
    }

    @Test
    @DisplayName("a lock converting through published reports reaches the audio hook")
    void theAudioHookHearsAnAcquisition() {
        ScienceClientState.accept(report(LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        ScienceClientState.accept(report(LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        assertEquals(List.of(LockCue.LOCK_ACQUIRED), heard);

        ScienceClientState.accept(report(LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        assertEquals(List.of(LockCue.LOCK_ACQUIRED, LockCue.LOCK_LOST), heard);
    }

    @Test
    @DisplayName("with no sink registered a transition is silent rather than an error")
    void noSinkIsSilent() {
        ScienceClientState.setLockCueSink(LockCueSink.NONE);
        ScienceClientState.accept(report(LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        ScienceClientState.accept(report(LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        assertTrue(heard.isEmpty());
    }

    @Test
    @DisplayName("NEGATIVE: ticking the client never advances a lock or raises a cue")
    void tickingNeverAdvancesALock() {
        ScienceClientState.accept(report(LockState.ACQUIRING, LockCause.PROGRESS, 0, 1000));

        for (int i = 0; i < 10_000; i++) {
            ScienceClientState.advanceTick(MOTION);
        }

        assertEquals(LockState.ACQUIRING, ScienceClientState.locks().track(0).readout().state(),
                "full progress is not a lock until a report says so");
        assertTrue(heard.isEmpty());
    }

    @Test
    @DisplayName("the client tick counts, and a tick is what advances the animation clock")
    void ticksAdvanceTheClock() {
        long before = ScienceClientState.tick();
        ScienceClientState.advanceTick(MOTION);
        ScienceClientState.advanceTick(MOTION);
        assertEquals(before + 2, ScienceClientState.tick());
    }

    @Test
    @DisplayName("reset forgets the report and every lock without raising a cue")
    void resetForgetsEverything() {
        ScienceClientState.accept(report(LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        ScienceClientState.reset();

        assertTrue(ScienceClientState.current().isEmpty());
        assertEquals(0, ScienceClientState.locks().size());
        assertTrue(heard.isEmpty(), "leaving a game is not losing a lock");
    }
}
