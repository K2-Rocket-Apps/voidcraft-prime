package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorPresentation.CauseKind;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: the client's memory of published locks — what it animates between, and when it raises
 * an audio cue.
 *
 * <p>Two properties matter more than the rest and get the sharpest tests. The client never moves a
 * lock on its own, and a value it shows is always one the server published.
 */
class LockTrackerTest {

    private static final AccessibilityConfig MOTION = AccessibilityConfig.defaults();
    private static final AccessibilityConfig STILL =
            new AccessibilityConfig(true, false, false, 1.0, false, true);
    private static final ContactToken A = new ContactToken(4L);
    private static final ContactToken B = new ContactToken(9L);

    /** Every cue raised, in order. */
    private record Raised(LockCue cue, ContactToken contact) {
    }

    private final List<Raised> raised = new ArrayList<>();
    private final LockTracker tracker = new LockTracker((cue, contact) -> raised.add(new Raised(cue, contact)));
    private long tick = 0;

    private static LockRow row(
            ContactToken contact, LockState state, LockCause cause, int quality, int progress) {
        return new LockRow(contact, state, cause, quality, progress, InterferenceBand.NONE);
    }

    private void publish(LockRow... rows) {
        tracker.accept(List.of(rows), tick);
    }

    private void run(int ticks, AccessibilityConfig config) {
        for (int i = 0; i < ticks; i++) {
            tick++;
            tracker.advance(tick, config);
        }
    }

    @Test
    @DisplayName("an acquisition converting to a lock raises one acquired cue, and only one")
    void acquiredIsRaisedOnceOnConversion() {
        publish(row(A, LockState.ACQUIRING, LockCause.DESIGNATED, 0, 0));
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 400));
        assertTrue(raised.isEmpty(), "progress alone is not an acquisition");

        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        assertEquals(List.of(new Raised(LockCue.LOCK_ACQUIRED, A)), raised);

        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 900, 1000));
        assertEquals(1, raised.size(), "a lock held is not acquired again");
    }

    @Test
    @DisplayName("a lock first seen already held raises nothing, so joining a game does not chime")
    void firstSightRaisesNoCue() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(B, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("a guiding lock breaking raises one lost cue, whatever broke it")
    void lostIsRaisedWhenAGuidingLockBreaks() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        assertEquals(List.of(new Raised(LockCue.LOCK_LOST, A)), raised);

        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(1, raised.size(), "the retained ticks after a loss are not more losses");
    }

    @Test
    @DisplayName("a degraded lock whose grace runs out is a lost lock")
    void aDegradedLockThatExpiresIsLost() {
        publish(row(A, LockState.DEGRADED, LockCause.QUALITY_FELL, 300, 1000));
        publish(row(A, LockState.BROKEN, LockCause.GRACE_EXPIRED, 0, 0));
        assertEquals(List.of(new Raised(LockCue.LOCK_LOST, A)), raised);
    }

    @Test
    @DisplayName("Issue #182: a deliberate release does not raise the lost cue, whatever broke it otherwise would")
    void undesignatingRaisesNoLostCue() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.UNDESIGNATED, 0, 0));
        assertTrue(raised.isEmpty(), "the crew let go on purpose; nothing was lost");

        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertTrue(raised.isEmpty(), "the retained ticks after a release are not a loss either");
    }

    @Test
    @DisplayName("Issue #182: a degraded lock the seat undesignates is also silent")
    void undesignatingADegradedLockRaisesNoLostCue() {
        publish(row(A, LockState.DEGRADED, LockCause.QUALITY_FELL, 300, 1000));
        publish(row(A, LockState.BROKEN, LockCause.UNDESIGNATED, 0, 0));
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("an acquisition dying is not a lost lock, because it never was one")
    void losingAnAcquisitionRaisesNoCue() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 300));
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("degrading and recovering raise no cue, since neither is an acquisition or a loss")
    void degradingAndRecoveringAreSilent() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000));
        publish(row(A, LockState.LOCKED, LockCause.QUALITY_RECOVERED, 800, 1000));
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("reacquiring after a loss and locking again is a second acquisition")
    void reacquisitionRaisesAcquiredAgain() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        publish(row(A, LockState.ACQUIRING, LockCause.REACQUIRED, 0, 500));
        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        assertEquals(
                List.of(new Raised(LockCue.LOCK_LOST, A), new Raised(LockCue.LOCK_ACQUIRED, A)),
                raised);
    }

    @Test
    @DisplayName("a lock that vanishes from the report raises nothing, because a release cannot be told from a loss")
    void aVanishedLockIsSilent() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish();
        assertEquals(0, tracker.size());
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("the reason a lock broke is still shown on the ticks after the wire stops carrying it")
    void theLossReasonSurvivesTheRetainedTick() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        assertEquals(CauseKind.CONTACT_LOST, tracker.track(0).readout().cause());

        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(CauseKind.CONTACT_LOST, tracker.track(0).readout().cause());
        assertEquals(LockCause.RETAINED, tracker.track(0).readout().committedCause(),
                "the committed cause is still what the server said");
    }

    @Test
    @DisplayName("a client that first sees a lock already retained does not invent why it broke")
    void anUnseenLossIsNotInvented() {
        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(CauseKind.RETAINED, tracker.track(0).readout().cause());
    }

    @Test
    @DisplayName("a remembered reason is dropped once the lock starts acquiring again")
    void theRememberedReasonEndsWithTheLoss() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.GRACE_EXPIRED, 0, 0));
        publish(row(A, LockState.ACQUIRING, LockCause.REACQUIRED, 0, 500));
        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(CauseKind.RETAINED, tracker.track(0).readout().cause(),
                "the second loss was never seen, so the first one's reason must not leak into it");
    }

    @Test
    @DisplayName("NEGATIVE: the client never advances a lock on its own, however long it waits")
    void theClientNeverAdvancesALockOnItsOwn() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 1000));
        LockIndicatorPresentation.Readout published = tracker.track(0).readout();

        run(20_000, MOTION);

        assertSame(published, tracker.track(0).readout(), "no tick may rebuild the published readout");
        assertEquals(LockState.ACQUIRING, tracker.track(0).readout().state(),
                "full progress is not a lock until the server says LOCKED");
        assertTrue(raised.isEmpty(), "and no cue is raised without a published transition");
    }

    @Test
    @DisplayName("NEGATIVE: a held lock is not degraded, broken, or re-acquired by the passage of time")
    void aHeldLockDoesNotDecayByItself() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        run(20_000, MOTION);
        assertEquals(LockState.LOCKED, tracker.track(0).readout().state());
        assertEquals(80, tracker.track(0).readout().qualityPercent());
        assertEquals(0.8, tracker.track(0).shownQuality(), 1e-9);
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("the tracker draws what was published when it disagrees with what a guess would say")
    void thePublishedValuesBeatAGuess() {
        // A guess from the numbers says: full progress means locked; high quality means not degraded;
        // low quality means degraded. The server said the opposite three times.
        publish(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 1000),
                row(B, LockState.DEGRADED, LockCause.QUALITY_FELL, 900, 1000));
        publish(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 1000),
                row(B, LockState.DEGRADED, LockCause.QUALITY_FELL, 900, 1000));
        run(500, MOTION);

        assertEquals(LockState.ACQUIRING, tracker.track(0).readout().state());
        assertEquals(LockState.DEGRADED, tracker.track(1).readout().state());
        assertTrue(raised.isEmpty());
    }

    @Test
    @DisplayName("displayed progress eases towards the published value and never passes it")
    void progressEasesButNeverOvershoots() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200));
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));

        double previous = tracker.track(0).shownProgress();
        assertEquals(0.2, previous, 1e-9, "publishing does not move the display; only ticks do");
        for (int i = 0; i < 200; i++) {
            run(1, MOTION);
            double shown = tracker.track(0).shownProgress();
            assertTrue(shown >= previous, "the arc must not go backwards while filling");
            assertTrue(shown <= 0.9 + 1e-12, "the arc must never run ahead of the server");
            previous = shown;
        }
        assertEquals(0.9, previous, 1e-9, "and it does arrive");
    }

    @Test
    @DisplayName("displayed progress falls towards a lower published value and never undershoots it")
    void progressDecaysWithoutUndershooting() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 300));
        double previous = tracker.track(0).shownProgress();
        for (int i = 0; i < 200; i++) {
            run(1, MOTION);
            double shown = tracker.track(0).shownProgress();
            assertTrue(shown <= previous);
            assertTrue(shown >= 0.3 - 1e-12);
            previous = shown;
        }
        assertEquals(0.3, previous, 1e-9);
    }

    @Test
    @DisplayName("the quality number is always the published one, even while the meter is still easing")
    void theNumberIsNeverEasedOnlyTheBar() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 900, 1000));
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 300, 1000));

        assertEquals(30, tracker.track(0).readout().qualityPercent());
        run(1, MOTION);
        assertEquals(30, tracker.track(0).readout().qualityPercent(), "text jumps at once");
        assertTrue(tracker.track(0).shownQuality() > 0.3, "while the bar is still on its way down");
        run(200, MOTION);
        assertEquals(0.3, tracker.track(0).shownQuality(), 1e-9);
    }

    @Test
    @DisplayName("reduced motion shows the published value at once, with nothing to wait for")
    void reducedMotionSnapsToThePublishedValue() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 100));
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        run(1, STILL);
        assertEquals(0.9, tracker.track(0).shownProgress(), 1e-12);
    }

    @Test
    @DisplayName("locking settles for a few ticks, and then is still")
    void locksSettleThenRest() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        run(3, MOTION);
        assertEquals(0.0, tracker.track(0).settle(), "nothing settles before there is a lock");

        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        tracker.advance(tick, MOTION);
        assertEquals(1.0, tracker.track(0).settle(), 1e-12);

        double previous = 1.0;
        for (int i = 0; i < LockMotion.SETTLE_TICKS; i++) {
            run(1, MOTION);
            double settle = tracker.track(0).settle();
            assertTrue(settle < previous, "settling must keep settling");
            previous = settle;
        }
        assertEquals(0.0, previous, 1e-12);
        run(50, MOTION);
        assertEquals(0.0, tracker.track(0).settle(), "and then it rests");
    }

    @Test
    @DisplayName("a viewer with reduced motion gets no settle, and the lock still reads as locked")
    void reducedMotionHasNoSettle() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        tracker.advance(tick, STILL);
        assertEquals(0.0, tracker.track(0).settle());
        assertEquals(LockState.LOCKED, tracker.track(0).readout().state());
        assertEquals(1, raised.size(), "the cue is about the lock, not the animation, and still fires");
    }

    @Test
    @DisplayName("losing a lock decays over a few ticks, and a viewer with reduced motion gets the end state")
    void lossDecaysUnlessMotionIsReduced() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        tracker.advance(tick, MOTION);
        assertEquals(1.0, tracker.track(0).lossFade(), 1e-12);
        run(LockMotion.LOSS_FADE_TICKS / 2, MOTION);
        double half = tracker.track(0).lossFade();
        assertTrue(half > 0.0 && half < 1.0);
        run(LockMotion.LOSS_FADE_TICKS, MOTION);
        assertEquals(0.0, tracker.track(0).lossFade(), 1e-12);

        LockTracker still = new LockTracker(LockCueSink.NONE);
        still.accept(List.of(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000)), 0);
        still.accept(List.of(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0)), 1);
        still.advance(1, STILL);
        assertEquals(0.0, still.track(0).lossFade());
    }

    @Test
    @DisplayName("the pulse is steady for anyone who asked for no flashing or no motion")
    void pulseIsSteadyWhenReduced() {
        AccessibilityConfig noFlash = new AccessibilityConfig(false, true, false, 1.0, false, true);
        boolean varies = false;
        for (long t = 0; t < 40; t++) {
            assertEquals(1.0, LockMotion.pulse(t, noFlash));
            assertEquals(1.0, LockMotion.pulse(t, STILL));
            double live = LockMotion.pulse(t, MOTION);
            assertTrue(live >= 0.6 - 1e-12 && live <= 1.0 + 1e-12, "pulse " + live + " left its range");
            varies |= live != LockMotion.pulse(0, MOTION);
        }
        assertTrue(varies, "an unreduced pulse actually pulses");
        assertEquals(LockMotion.pulse(17, MOTION), LockMotion.pulse(17, MOTION), "and it is deterministic");
    }

    @Test
    @DisplayName("tracks follow the order the server published them in")
    void orderFollowsTheReport() {
        publish(
                row(B, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000),
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200));
        assertEquals(2, tracker.size());
        assertEquals(B, tracker.track(0).readout().contact());
        assertEquals(A, tracker.track(1).readout().contact());
    }

    @Test
    @DisplayName("a track keeps its animation when the report reorders around it")
    void aTrackSurvivesReordering() {
        publish(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200),
                row(B, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200));
        publish(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900),
                row(B, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200));
        run(3, MOTION);
        double aBefore = tracker.track(0).shownProgress();
        assertTrue(aBefore > 0.2 && aBefore < 0.9, "A is mid-arc");

        publish(
                row(B, LockState.ACQUIRING, LockCause.PROGRESS, 0, 200),
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900));
        assertEquals(A, tracker.track(1).readout().contact());
        assertEquals(aBefore, tracker.track(1).shownProgress(), 1e-12,
                "reordering must not restart A's arc from the published value");
    }

    @Test
    @DisplayName("the tracker holds no more locks than one report can carry")
    void theTrackerIsBounded() {
        List<LockRow> rows = new ArrayList<>();
        for (long i = 1; i <= LockProjection.MAXIMUM_PER_OBSERVER + 8; i++) {
            rows.add(row(new ContactToken(i), LockState.ACQUIRING, LockCause.PROGRESS, 0, 100));
        }
        tracker.accept(rows, tick);
        assertEquals(LockProjection.MAXIMUM_PER_OBSERVER, tracker.size());
    }

    @Test
    @DisplayName("reset forgets every lock and raises nothing")
    void resetForgetsEverything() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        tracker.reset();
        assertEquals(0, tracker.size());
        assertTrue(raised.isEmpty(), "leaving a game is not losing a lock");

        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        assertTrue(raised.isEmpty(), "and a lock seen again after a reset is first sight again");
    }

    @Test
    @DisplayName("what a surface caches on a track survives ticks and goes when the published lock changes")
    void theRenderCacheFollowsThePublishedReadout() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 300));
        Object cached = new Object();
        tracker.track(0).renderCache(cached);

        run(50, MOTION);
        assertSame(cached, tracker.track(0).renderCache(), "animating never invalidates what was built");

        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 300));
        assertSame(cached, tracker.track(0).renderCache(), "a repeat of the same report changes nothing");

        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 400));
        assertNull(tracker.track(0).renderCache(), "a new published value must be rebuilt, not shown stale");
    }

    @Test
    @DisplayName("the same report arriving again changes nothing and raises no cue")
    void anIdenticalReportChangesNothing() {
        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 400));
        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));
        LockIndicatorPresentation.Readout before = tracker.track(0).readout();
        int cuesBefore = raised.size();

        publish(row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000));

        assertSame(before, tracker.track(0).readout(),
                "an equal report keeps the very same readout, which is what lets a surface's cache hit");
        assertEquals(cuesBefore, raised.size(), "a repeat of the acquiring report must not chime again");
        assertEquals(1, tracker.size());
    }

    @Test
    @DisplayName("a surface's cache survives an equal report and is dropped by a changed one")
    void anEqualReportKeepsTheCacheAndAChangedOneDropsIt() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        Object cached = new Object();
        tracker.track(0).renderCache(cached);

        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        assertSame(cached, tracker.track(0).renderCache());

        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 700, 1000));
        assertNull(tracker.track(0).renderCache());
    }

    @Test
    @DisplayName("cues are raised after every lock in the report is committed, so a sink sees the whole picture")
    void cuesAreRaisedAfterTheTrackerIsCommitted() {
        List<String> seen = new ArrayList<>();
        LockTracker[] holder = new LockTracker[1];
        holder[0] = new LockTracker((cue, contact) -> seen.add(
                cue + ":" + holder[0].size() + ":" + holder[0].track(0).readout().state()
                        + ":" + holder[0].track(1).readout().state()));
        holder[0].accept(List.of(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900),
                row(B, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000)), tick);

        holder[0].accept(List.of(
                row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000),
                row(B, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0)), tick + 1);

        assertEquals(List.of(
                "LOCK_ACQUIRED:2:LOCKED:BROKEN",
                "LOCK_LOST:2:LOCKED:BROKEN"), seen,
                "both transitions are already in place when the first cue is heard");
    }

    @Test
    @DisplayName("a sink that throws does not tear the tracker, and the other cues are still delivered")
    void aThrowingSinkDoesNotTearTheTracker() {
        List<LockCue> delivered = new ArrayList<>();
        LockTracker fragile = new LockTracker((cue, contact) -> {
            delivered.add(cue);
            if (delivered.size() == 1) {
                throw new IllegalStateException("the sound engine is not ready");
            }
        });
        fragile.accept(List.of(
                row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 900),
                row(B, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000)), tick);

        assertThrows(IllegalStateException.class, () -> fragile.accept(List.of(
                row(A, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000),
                row(B, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0)), tick + 1),
                "the sink's failure is not swallowed");

        assertEquals(List.of(LockCue.LOCK_ACQUIRED, LockCue.LOCK_LOST), delivered,
                "one bad call must not cost the crew the cue after it");
        assertEquals(2, fragile.size(), "and no lock is lost from the tracker");
        assertEquals(LockState.LOCKED, fragile.track(0).readout().state());
        assertEquals(LockState.BROKEN, fragile.track(1).readout().state());
    }

    @Test
    @DisplayName("a lock first seen already broken for a known reason shows that reason and keeps it")
    void aFirstSeenLossKeepsItsReason() {
        publish(row(A, LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0));
        assertEquals(CauseKind.CONTACT_LOST, tracker.track(0).readout().cause());
        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(CauseKind.CONTACT_LOST, tracker.track(0).readout().cause(),
                "the reason published the tick it was first seen is worth keeping");
    }

    @Test
    @DisplayName("every cause that ends a lock is remembered through the retained ticks")
    void everyLossCauseIsRemembered() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000),
                row(B, LockState.DEGRADED, LockCause.QUALITY_FELL, 300, 1000));
        publish(row(A, LockState.BROKEN, LockCause.KNOWLEDGE_LOST, 0, 0),
                row(B, LockState.BROKEN, LockCause.GRACE_EXPIRED, 0, 0));
        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0),
                row(B, LockState.BROKEN, LockCause.RETAINED, 0, 0));

        assertEquals(CauseKind.CONTACT_LOST, tracker.track(0).readout().cause());
        assertEquals(CauseKind.GRACE_EXPIRED, tracker.track(1).readout().cause());
        assertEquals(2, raised.size(), "and both losses were raised once each");
    }

    @Test
    @DisplayName("a deliberate release is remembered through the retained ticks too, but reads apart from a loss")
    void undesignatedReasonIsRememberedButNotALoss() {
        publish(row(A, LockState.LOCKED, LockCause.SUSTAINED, 800, 1000));
        publish(row(A, LockState.BROKEN, LockCause.UNDESIGNATED, 0, 0));
        assertEquals(CauseKind.UNDESIGNATED, tracker.track(0).readout().cause());

        publish(row(A, LockState.BROKEN, LockCause.RETAINED, 0, 0));
        assertEquals(CauseKind.UNDESIGNATED, tracker.track(0).readout().cause(),
                "the deliberate-release reason survives the retained tick the same way a loss does");
        assertTrue(raised.isEmpty(), "and it was never a loss to begin with");
    }

    @Test
    @DisplayName("a contact's tier from the same report decides whether a stalled acquisition asks for classification")
    void theContactTierDecidesTheStalledReading() {
        tracker.accept(List.of(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 0)), tick,
                token -> Optional.of(ScanTier.BASIC));
        assertEquals(CauseKind.UNCLASSIFIED, tracker.track(0).readout().cause());

        tracker.accept(List.of(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 0)), tick + 1,
                token -> Optional.of(ScanTier.DEEP));
        assertEquals(CauseKind.WEAK_TRACK, tracker.track(0).readout().cause(),
                "the same lock reads differently once the contact has been scanned deeper");

        publish(row(A, LockState.ACQUIRING, LockCause.PROGRESS, 0, 0));
        assertEquals(CauseKind.WEAK_TRACK, tracker.track(0).readout().cause(),
                "and with no tier supplied the tracker makes no claim about classification");
    }
}
