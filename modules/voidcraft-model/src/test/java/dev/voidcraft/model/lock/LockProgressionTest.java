package dev.voidcraft.model.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class LockProgressionTest {

    private static final LockTuning TUNING = LockTuning.DEFAULT;
    private static final int GOOD = 800;
    private static final int MARGINAL = 320;
    private static final int COLLAPSED = 50;

    private static LockCycle acquiredLock() {
        LockCycle cycle = LockProgression.begin(TUNING).cycle();
        for (int tick = 0; tick < TUNING.acquireTicks(); tick++) {
            cycle = LockProgression.advance(cycle, GOOD, 0, true, true, TUNING).cycle();
        }
        return cycle;
    }

    @Nested
    @DisplayName("acquisition")
    class Acquisition {

        @Test
        @DisplayName("a designation opens an acquisition with no progress and no guidance")
        void begins() {
            LockStep step = LockProgression.begin(TUNING);
            assertEquals(LockCause.DESIGNATED, step.cause());
            assertEquals(LockState.ACQUIRING, step.cycle().state());
            assertEquals(0, step.cycle().progressPermille());
            assertFalse(step.cycle().guiding());
        }

        @Test
        @DisplayName("a lock converts after exactly the tuned number of qualifying ticks")
        void convertsOnSchedule() {
            LockCycle cycle = LockProgression.begin(TUNING).cycle();
            for (int tick = 1; tick < TUNING.acquireTicks(); tick++) {
                LockStep step = LockProgression.advance(cycle, GOOD, 0, true, true, TUNING);
                assertEquals(LockCause.PROGRESS, step.cause(), "tick " + tick + " must still be acquiring");
                assertEquals(LockState.ACQUIRING, step.cycle().state());
                cycle = step.cycle();
            }
            LockStep last = LockProgression.advance(cycle, GOOD, 0, true, true, TUNING);
            assertEquals(LockCause.ACQUIRED, last.cause());
            assertEquals(LockState.LOCKED, last.cycle().state());
            assertEquals(1000, last.cycle().progressPermille());
        }

        @Test
        @DisplayName("quality below the acquisition threshold bleeds progress away instead of locking")
        void stalls() {
            LockCycle cycle = LockProgression.advance(
                    LockProgression.begin(TUNING).cycle(), GOOD, 0, true, true, TUNING).cycle();
            int earned = cycle.progressPermille();
            assertTrue(earned > 0);
            LockStep step = LockProgression.advance(cycle, MARGINAL, 0, true, true, TUNING);
            assertEquals(LockCause.PROGRESS, step.cause());
            assertEquals(LockState.ACQUIRING, step.cycle().state());
            assertEquals(Math.max(0, earned - TUNING.progressDecayPermille()),
                    step.cycle().progressPermille());
        }

        @Test
        @DisplayName("an acquisition in progress guides nothing, however far along it is")
        void acquisitionDoesNotGuide() {
            LockCycle cycle = LockProgression.begin(TUNING).cycle();
            for (int tick = 1; tick < TUNING.acquireTicks(); tick++) {
                cycle = LockProgression.advance(cycle, GOOD, 0, true, true, TUNING).cycle();
                assertEquals(0, LockProgression.deliveredQualityPermille(cycle, GOOD, 0, TUNING));
            }
        }

        @Test
        @DisplayName("an acquisition the seat stopped designating also breaks as undesignated")
        void undesignatingAnAcquisitionBreaksAsUndesignated() {
            LockCycle cycle = LockProgression.begin(TUNING).cycle();
            LockStep step = LockProgression.advance(cycle, 0, 0, true, false, TUNING);
            assertEquals(LockCause.UNDESIGNATED, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }
    }

    @Nested
    @DisplayName("holding and losing")
    class Holding {

        @Test
        @DisplayName("a held lock sustains while quality stays at the hold threshold")
        void sustains() {
            LockStep step = LockProgression.advance(
                    acquiredLock(), TUNING.holdThresholdPermille(), 0, true, true, TUNING);
            assertEquals(LockCause.SUSTAINED, step.cause());
            assertEquals(LockState.LOCKED, step.cycle().state());
        }

        @Test
        @DisplayName("falling quality degrades the lock, and recovering quality restores it")
        void degradesAndRecovers() {
            LockStep fell = LockProgression.advance(acquiredLock(), MARGINAL - 50, 0, true, true, TUNING);
            assertEquals(LockCause.QUALITY_FELL, fell.cause());
            assertEquals(LockState.DEGRADED, fell.cycle().state());
            LockStep recovered = LockProgression.advance(fell.cycle(), GOOD, 0, true, true, TUNING);
            assertEquals(LockCause.QUALITY_RECOVERED, recovered.cause());
            assertEquals(LockState.LOCKED, recovered.cycle().state());
        }

        @Test
        @DisplayName("a degraded lock the seat stopped designating also breaks as undesignated")
        void undesignatingADegradedLockBreaksAsUndesignated() {
            LockCycle degraded =
                    LockProgression.advance(acquiredLock(), MARGINAL - 50, 0, true, true, TUNING).cycle();
            LockStep step = LockProgression.advance(degraded, 0, 0, true, false, TUNING);
            assertEquals(LockCause.UNDESIGNATED, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }

        @Test
        @DisplayName("a degraded lock runs its grace clock down and then breaks")
        void graceExpires() {
            LockCycle cycle = LockProgression.advance(
                    acquiredLock(), MARGINAL - 50, 0, true, true, TUNING).cycle();
            assertEquals(TUNING.graceTicks(), cycle.graceTicksRemaining());
            for (int tick = 1; tick < TUNING.graceTicks(); tick++) {
                LockStep step = LockProgression.advance(cycle, MARGINAL - 50, 0, true, true, TUNING);
                assertEquals(LockState.DEGRADED, step.cycle().state(), "tick " + tick);
                cycle = step.cycle();
            }
            LockStep broke = LockProgression.advance(cycle, MARGINAL - 50, 0, true, true, TUNING);
            assertEquals(LockCause.GRACE_EXPIRED, broke.cause());
            assertEquals(LockState.BROKEN, broke.cycle().state());
        }

        @Test
        @DisplayName("a collapsed signal breaks the lock at once, without spending grace")
        void signalLoss() {
            LockStep step = LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING);
            assertEquals(LockCause.SIGNAL_LOST, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }

        @Test
        @DisplayName("knowledge going breaks the lock however good the last quality was")
        void knowledgeLoss() {
            LockStep step = LockProgression.advance(acquiredLock(), GOOD, 0, false, true, TUNING);
            assertEquals(LockCause.KNOWLEDGE_LOST, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }

        @Test
        @DisplayName("a lock the seat stopped designating breaks as undesignated, not a signal loss")
        void undesignationBreaksAsUndesignated() {
            LockStep step = LockProgression.advance(acquiredLock(), 0, 0, true, false, TUNING);
            assertEquals(LockCause.UNDESIGNATED, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }

        @Test
        @DisplayName("knowledge loss still wins over undesignation when both are true")
        void knowledgeLossOutranksUndesignation() {
            LockStep step = LockProgression.advance(acquiredLock(), 0, 0, false, false, TUNING);
            assertEquals(LockCause.KNOWLEDGE_LOST, step.cause());
            assertEquals(LockState.BROKEN, step.cycle().state());
        }

        @Test
        @DisplayName("a degraded lock delivers a tuned fraction; a held one delivers all of it")
        void deliveredQuality() {
            LockCycle held = acquiredLock();
            assertEquals(GOOD, LockProgression.deliveredQualityPermille(held, GOOD, 0, TUNING));
            LockCycle degraded =
                    LockProgression.advance(held, MARGINAL - 50, 0, true, true, TUNING).cycle();
            assertEquals((MARGINAL - 50) * TUNING.degradedQualityPermille() / 1000,
                    LockProgression.deliveredQualityPermille(degraded, MARGINAL - 50, 0, TUNING));
        }
    }

    @Nested
    @DisplayName("reacquisition")
    class Reacquisition {

        @Test
        @DisplayName("a broken lock is retained, then released when its window runs out")
        void retentionExpires() {
            LockCycle cycle = LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING).cycle();
            assertEquals(TUNING.reacquireWindowTicks(), cycle.retentionTicksRemaining());
            for (int tick = 1; tick < TUNING.reacquireWindowTicks(); tick++) {
                LockStep step = LockProgression.advance(cycle, COLLAPSED, 0, true, true, TUNING);
                assertEquals(LockCause.RETAINED, step.cause(), "tick " + tick);
                cycle = step.cycle();
            }
            LockStep released = LockProgression.advance(cycle, COLLAPSED, 0, true, true, TUNING);
            assertEquals(LockCause.EXPIRED, released.cause());
            assertEquals(LockState.RELEASED, released.cycle().state());
        }

        @Test
        @DisplayName("a returning target reacquires rather than being handed its lock back")
        void reacquiresIntoAnAcquisition() {
            LockCycle broken =
                    LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING).cycle();
            LockStep step = LockProgression.advance(broken, GOOD, 0, true, true, TUNING);
            assertEquals(LockCause.REACQUIRED, step.cause());
            assertEquals(LockState.ACQUIRING, step.cycle().state());
            assertFalse(step.cycle().guiding(), "a reacquisition still guides nothing");
        }

        @Test
        @DisplayName("reacquisition is cheaper than acquisition, or retaining a lock is worse than not")
        void reacquisitionIsCheaperThanAcquisition() {
            LockCycle broken =
                    LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING).cycle();
            LockStep reacquired = LockProgression.advance(broken, GOOD, 0, true, true, TUNING);

            assertTrue(reacquired.cycle().progressPermille()
                            > LockProgression.begin(TUNING).cycle().progressPermille(),
                    "a retained lock must keep something, or the window buys nothing");
            assertEquals(TUNING.reacquireProgressPermille(),
                    reacquired.cycle().progressPermille());
        }

        @Test
        @DisplayName("reacquisition converts at the hold threshold, not the harder acquire one")
        void reacquisitionConvertsAtTheHoldThreshold() {
            LockCycle broken =
                    LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING).cycle();
            int between = (TUNING.holdThresholdPermille() + TUNING.acquireThresholdPermille()) / 2;
            assertTrue(between < TUNING.acquireThresholdPermille());

            LockStep step = LockProgression.advance(broken, between, 0, true, true, TUNING);

            assertEquals(LockCause.REACQUIRED, step.cause(),
                    "a quality too weak to start a fresh acquisition still restarts a retained one");
        }

        @Test
        @DisplayName("a broken lock whose target is gone is retained, not reacquired")
        void unplottedDoesNotReacquire() {
            LockCycle broken =
                    LockProgression.advance(acquiredLock(), COLLAPSED, 0, true, true, TUNING).cycle();
            LockStep step = LockProgression.advance(broken, GOOD, 0, false, true, TUNING);
            assertEquals(LockCause.RETAINED, step.cause());
        }
    }

    @Nested
    @DisplayName("electronic warfare")
    class Interference {

        @Test
        @DisplayName("interference that changes no outcome is the reason for nothing")
        void inertJammingIsNotACause() {
            LockStep step = LockProgression.advance(acquiredLock(), 1000, 100, true, true, TUNING);
            assertEquals(LockCause.SUSTAINED, step.cause());
            assertEquals(LockState.LOCKED, step.cycle().state());
        }

        @Test
        @DisplayName("interference that pushes a good solution under the hold threshold degrades it")
        void jammingDegrades() {
            LockStep step = LockProgression.advance(acquiredLock(), 500, 800, true, true, TUNING);
            assertEquals(LockCause.INTERFERENCE, step.cause());
            assertEquals(LockState.DEGRADED, step.cycle().state());
        }

        @Test
        @DisplayName("jamming never breaks a lock in one tick, however hard it is applied")
        void jammingNeverBreaksOutright() {
            LockStep step = LockProgression.advance(acquiredLock(), 1000, 1000, true, true, TUNING);
            assertEquals(LockCause.INTERFERENCE, step.cause());
            assertEquals(LockState.DEGRADED, step.cycle().state());
        }

        @Test
        @DisplayName("sustained jamming still loses the lock, through the grace clock")
        void sustainedJammingBreaksThroughGrace() {
            LockCycle cycle = acquiredLock();
            LockCause last = null;
            for (int tick = 0; tick <= TUNING.graceTicks(); tick++) {
                LockStep step = LockProgression.advance(cycle, 1000, 1000, true, true, TUNING);
                cycle = step.cycle();
                last = step.cause();
            }
            assertEquals(LockCause.GRACE_EXPIRED, last);
            assertEquals(LockState.BROKEN, cycle.state());
        }

        @Test
        @DisplayName("a genuinely collapsed signal still breaks at once even while jamming runs")
        void realSignalLossIsNotLaunderedAsInterference() {
            LockStep step = LockProgression.advance(acquiredLock(), COLLAPSED, 900, true, true, TUNING);
            assertEquals(LockCause.SIGNAL_LOST, step.cause());
        }

        @Test
        @DisplayName("interference stalls an acquisition instead of ending it")
        void jammingStallsAcquisition() {
            LockCycle cycle = LockProgression.advance(
                    LockProgression.begin(TUNING).cycle(), GOOD, 0, true, true, TUNING).cycle();
            LockStep step = LockProgression.advance(cycle, GOOD, 900, true, true, TUNING);
            assertEquals(LockCause.INTERFERENCE, step.cause());
            assertEquals(LockState.ACQUIRING, step.cycle().state());
        }

        @Test
        @DisplayName("interference scales quality down and is reported through the delivered value")
        void effectiveQuality() {
            assertEquals(800, LockProgression.effectiveQualityPermille(1000, 200));
            assertEquals(0, LockProgression.effectiveQualityPermille(1000, 1000));
            assertEquals(500, LockProgression.effectiveQualityPermille(500, 0));
        }
    }

    @Nested
    @DisplayName("refusals")
    class Refusals {

        @Test
        @DisplayName("only a retained lock advances")
        void unretained() {
            LockCycle unlocked = new LockCycle(LockState.UNLOCKED, 0, 0, 0);
            assertThrows(IllegalArgumentException.class,
                    () -> LockProgression.advance(unlocked, GOOD, 0, true, true, TUNING));
            LockCycle released = new LockCycle(LockState.RELEASED, 0, 0, 0);
            assertThrows(IllegalArgumentException.class,
                    () -> LockProgression.advance(released, GOOD, 0, true, true, TUNING));
        }

        @Test
        @DisplayName("quality and interference outside permille are refused")
        void outOfRange() {
            LockCycle held = acquiredLock();
            assertThrows(IllegalArgumentException.class,
                    () -> LockProgression.advance(held, 1001, 0, true, true, TUNING));
            assertThrows(IllegalArgumentException.class,
                    () -> LockProgression.advance(held, GOOD, -1, true, true, TUNING));
        }
    }
}
