package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldFrequencyMathTest {

    /** Two emitters give 64 nominal capacity; collapse at heat 60, matching {@code tuning()}. */
    private static ShieldTuning powerTuning() {
        return new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
    }

    /** Excellent within 0.5 GHz (500), partial within 2.0 GHz (200 -> 20%), poor within 5.0 GHz. */
    private static ShieldFrequencyTuning curve() {
        return new ShieldFrequencyTuning(
                20, 200,
                5, 20, 50,
                500, 200, 50, 0,
                1000, 40,
                250);
    }

    private static ShieldRegionState region(double capacity, double charge, double frequency) {
        return new ShieldRegionState(
                ShieldRegion.FORWARD, capacity, charge, true, false, frequency, List.of());
    }

    // ---- match curve ----

    @Test
    @DisplayName("distance at or inside the excellent threshold bypasses the excellent value")
    void excellentZoneBoundary() {
        assertEquals(500, ShieldFrequencyMath.bypassPermille(curve(), 0, 0));
        assertEquals(500, ShieldFrequencyMath.bypassPermille(curve(), 5, 0));
    }

    @Test
    @DisplayName("distance just past the excellent threshold drops to the partial value")
    void partialZoneBoundary() {
        assertEquals(200, ShieldFrequencyMath.bypassPermille(curve(), 6, 0));
        assertEquals(200, ShieldFrequencyMath.bypassPermille(curve(), 20, 0));
    }

    @Test
    @DisplayName("distance just past the partial threshold drops to the poor value")
    void poorZoneBoundary() {
        assertEquals(50, ShieldFrequencyMath.bypassPermille(curve(), 21, 0));
        assertEquals(50, ShieldFrequencyMath.bypassPermille(curve(), 50, 0));
    }

    @Test
    @DisplayName("distance past the poor threshold is out of range")
    void outOfRangeBoundary() {
        assertEquals(0, ShieldFrequencyMath.bypassPermille(curve(), 51, 0));
        assertEquals(0, ShieldFrequencyMath.bypassPermille(curve(), 990, 0));
    }

    @Test
    @DisplayName("reinforcement reduces bypass and never below zero")
    void reinforcementReducesBypass() {
        // Excellent-zone base 500, minus 200 (500 reinforcement * 40 per hundred / 100).
        assertEquals(300, ShieldFrequencyMath.bypassPermille(curve(), 0, 500));
        // Excellent-zone base 500, minus 400 (1000 reinforcement * 40 per hundred / 100).
        assertEquals(100, ShieldFrequencyMath.bypassPermille(curve(), 0, 1000));
        // Poor-zone base 50, minus 200 clamps at zero rather than going negative.
        assertEquals(0, ShieldFrequencyMath.bypassPermille(curve(), 21, 500));
    }

    @Test
    @DisplayName("reinforcement above the tuned maximum clamps rather than over-reducing")
    void reinforcementClampsToMaximum() {
        assertEquals(
                ShieldFrequencyMath.bypassPermille(curve(), 0, 1000),
                ShieldFrequencyMath.bypassPermille(curve(), 0, 5000));
    }

    @Test
    @DisplayName("match distance is the absolute difference")
    void matchDistanceIsAbsoluteDifference() {
        assertEquals(40, ShieldFrequencyMath.matchDistanceDeciGhz(100, 60));
        assertEquals(40, ShieldFrequencyMath.matchDistanceDeciGhz(60, 100));
        assertEquals(0, ShieldFrequencyMath.matchDistanceDeciGhz(500, 500));
    }

    // ---- modulation ----

    @Test
    @DisplayName("phase wraps at the configured period")
    void phaseWraps() {
        assertEquals(1, ShieldFrequencyMath.nextPhase(0, 10));
        assertEquals(0, ShieldFrequencyMath.nextPhase(9, 10));
    }

    @Test
    @DisplayName("zero amplitude locks the radiated frequency to the clamped target")
    void zeroAmplitudeLocksToTarget() {
        assertEquals(500, ShieldFrequencyMath.modulatedFrequencyDeciGhz(500, 0, 37, 200));
        assertEquals(
                ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ,
                ShieldFrequencyMath.modulatedFrequencyDeciGhz(2000, 0, 0, 200));
    }

    @Test
    @DisplayName("the oscillation reaches -amplitude at phase zero and +amplitude at the half period")
    void oscillationBoundaries() {
        int target = 500;
        int amplitude = 20;
        int period = 200;
        assertEquals(target - amplitude,
                ShieldFrequencyMath.modulatedFrequencyDeciGhz(target, amplitude, 0, period));
        assertEquals(target + amplitude,
                ShieldFrequencyMath.modulatedFrequencyDeciGhz(target, amplitude, period / 2, period));
    }

    @Test
    @DisplayName("modulation output never leaves the fixed design range")
    void modulationClampsToDesignRange() {
        for (int phase = 0; phase < 50; phase++) {
            int low = ShieldFrequencyMath.modulatedFrequencyDeciGhz(
                    ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + 5, 50, phase, 50);
            int high = ShieldFrequencyMath.modulatedFrequencyDeciGhz(
                    ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ - 5, 50, phase, 50);
            assertTrue(low >= ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ);
            assertTrue(high <= ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ);
        }
    }

    @Test
    @DisplayName("stepping with zero amplitude converges and then stops changing the region")
    void stepConvergesWithZeroAmplitude() {
        ShieldFrequencyTuning idle = new ShieldFrequencyTuning(
                0, 200, 5, 20, 50, 500, 200, 50, 0, 1000, 40, 250);
        ShieldRegionState state = region(64.0, 32.0, 0.0).withFrequencyTarget(500);
        ShieldRegionState first = ShieldFrequencyMath.step(state, idle);
        assertEquals(50.0, first.frequency());
        assertEquals(0, first.modulationPhaseTicks());
        ShieldRegionState second = ShieldFrequencyMath.step(first, idle);
        assertEquals(first, second);
    }

    @Test
    @DisplayName("stepping with positive amplitude advances the phase every tick")
    void stepAdvancesPhaseWithPositiveAmplitude() {
        ShieldFrequencyTuning oscillating = new ShieldFrequencyTuning(
                20, 200, 5, 20, 50, 500, 200, 50, 0, 1000, 40, 250);
        ShieldRegionState state = region(64.0, 32.0, 50.0).withFrequencyTarget(500);
        ShieldRegionState first = ShieldFrequencyMath.step(state, oscillating);
        assertEquals(1, first.modulationPhaseTicks());
        ShieldRegionState second = ShieldFrequencyMath.step(first, oscillating);
        assertEquals(2, second.modulationPhaseTicks());
    }

    // ---- impact resolution ----

    @Test
    @DisplayName("an excellent match bypasses about half the incoming energy")
    void excellentMatchBypassesHalf() {
        ShieldRegionState state = region(64.0, 64.0, 50.0);
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 500);
        assertEquals(500, outcome.bypassPermille());
        assertEquals(20, outcome.bypassedEnergy());
        assertEquals(20, outcome.absorbedEnergy());
        assertEquals(0, outcome.overflowEnergy());
        assertEquals(44.0, outcome.next().charge());
        // 20 of 64 nominal capacity is 312 permille, at or above the tuned 250 heavy threshold.
        assertEquals(ShieldImpactSeverity.HEAVY, outcome.severity());
        assertFalse(outcome.collapsedThisImpact());
    }

    @Test
    @DisplayName("incoming energy always splits exactly into bypassed, absorbed, and overflow")
    void energyIdentityHoldsAcrossZones() {
        ShieldRegionState state = region(64.0, 30.0, 50.0);
        for (int attacker : new int[] {500, 520, 550, 999}) {
            ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                    state, powerTuning(), curve(), 77, attacker);
            assertEquals(77, outcome.bypassedEnergy() + outcome.absorbedEnergy()
                    + outcome.overflowEnergy());
        }
    }

    @Test
    @DisplayName("absorption exceeding remaining charge overflows and collapses the region")
    void overflowCollapsesRegion() {
        ShieldRegionState state = region(64.0, 10.0, 50.0);
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 500);
        // Bypass 500 permille of 40 leaves 20 to try the shield; only 10 charge remains, so 10
        // is absorbed and 10 overflows.
        assertEquals(10, outcome.absorbedEnergy());
        assertEquals(10, outcome.overflowEnergy());
        assertTrue(outcome.collapsedThisImpact());
        assertEquals(ShieldImpactSeverity.COLLAPSE, outcome.severity());
        assertTrue(outcome.next().collapsed());
        assertEquals(0.0, outcome.next().charge());
        assertEquals(0, outcome.next().overcharge());
        assertEquals(powerTuning().collapseRecoveryTicks(), outcome.next().recoveryTicksRemaining());
    }

    @Test
    @DisplayName("a heavy impact is classified by the tuned permille-of-capacity threshold")
    void heavyImpactClassification() {
        ShieldRegionState state = region(1000.0, 1000.0, 50.0);
        ShieldImpactOutcome weak = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 200, 500);
        assertEquals(ShieldImpactSeverity.WEAK, weak.severity());
        ShieldImpactOutcome heavy = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 600, 500);
        assertEquals(ShieldImpactSeverity.HEAVY, heavy.severity());
    }

    @Test
    @DisplayName("a full bypass with no absorption reports NONE severity and no charge change")
    void fullBypassIsNoneSeverity() {
        ShieldFrequencyTuning fullBypassOnMatch = new ShieldFrequencyTuning(
                0, 200, 5, 20, 50, 1000, 200, 50, 0, 1000, 40, 250);
        ShieldRegionState state = region(64.0, 64.0, 50.0);
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), fullBypassOnMatch, 40, 500);
        assertEquals(1000, outcome.bypassPermille());
        assertEquals(40, outcome.bypassedEnergy());
        assertEquals(0, outcome.absorbedEnergy());
        assertEquals(64.0, outcome.next().charge());
        assertEquals(ShieldImpactSeverity.NONE, outcome.severity());
    }

    @Test
    @DisplayName("a disabled region absorbs nothing: every non-bypassed unit overflows")
    void disabledRegionAbsorbsNothing() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 64.0, false, false, 50.0, List.of());
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 500);
        assertEquals(0, outcome.absorbedEnergy());
        assertEquals(20, outcome.overflowEnergy());
        assertFalse(outcome.next().collapsed());
        assertFalse(outcome.collapsedThisImpact());
    }

    @Test
    @DisplayName("an already-collapsed region absorbs nothing and cannot collapse a second time")
    void collapsedRegionCannotCollapseTwice() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, true, 50.0, List.of(),
                0, 0, 0, 0, 5, 1000);
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 500);
        assertFalse(outcome.collapsedThisImpact());
        assertTrue(outcome.next().collapsed());
        assertEquals(5, outcome.next().recoveryTicksRemaining());
        assertEquals(0, outcome.absorbedEnergy());
    }

    // ---- a face with no emitter and no charge has nothing to break ----

    private static ShieldRegionState emptyFace(boolean enabled, boolean collapsed, int recovery,
            List<dev.voidcraft.model.component.ComponentKey> emitters) {
        return new ShieldRegionState(
                ShieldRegion.STARBOARD, 64.0, 0.0, enabled, collapsed, 50.0, emitters,
                0, 0, 0, 0, recovery, 1000);
    }

    private static dev.voidcraft.model.component.ComponentKey emitter() {
        return new dev.voidcraft.model.component.ComponentKey(1L);
    }

    @Test
    @DisplayName("a face with no emitter and no charge is not collapsed by a hit: no shield event, state unchanged")
    void aFaceWithNoEmitterAndNoChargeHasNothingToBreak() {
        ShieldRegionState state = emptyFace(true, false, 0, List.of());
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 500);
        assertFalse(outcome.collapsedThisImpact(), "there was no shield to collapse");
        assertEquals(ShieldImpactSeverity.NONE, outcome.severity(), "no shield event to the eye or the ear");
        assertEquals(state, outcome.next(), "no collapse, no recovery countdown");
        assertEquals(20, outcome.bypassedEnergy());
        assertEquals(0, outcome.absorbedEnergy());
        assertEquals(20, outcome.overflowEnergy());
    }

    @Test
    @DisplayName("the hull is handed exactly the joules a drained face with emitters hands it")
    void theHullGetsTheSameJoulesAsFromADrainedFaceWithEmitters() {
        ShieldImpactOutcome empty = ShieldFrequencyMath.resolveImpact(
                emptyFace(true, false, 0, List.of()), powerTuning(), curve(), 40, 500);
        ShieldImpactOutcome drained = ShieldFrequencyMath.resolveImpact(
                emptyFace(true, false, 0, List.of(emitter())), powerTuning(), curve(), 40, 500);
        assertEquals(drained.bypassPermille(), empty.bypassPermille());
        assertEquals(drained.bypassedEnergy(), empty.bypassedEnergy());
        assertEquals(drained.absorbedEnergy(), empty.absorbedEnergy());
        assertEquals(drained.overflowEnergy(), empty.overflowEnergy());
    }

    @Test
    @DisplayName("a face with emitters drained to 0 still collapses, as before")
    void aFaceWithEmittersDrainedToZeroStillCollapses() {
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                emptyFace(true, false, 0, List.of(emitter())), powerTuning(), curve(), 40, 500);
        assertTrue(outcome.collapsedThisImpact());
        assertEquals(ShieldImpactSeverity.COLLAPSE, outcome.severity());
        assertTrue(outcome.next().collapsed());
        assertEquals(powerTuning().collapseRecoveryTicks(), outcome.next().recoveryTicksRemaining());
    }

    @Test
    @DisplayName("a disabled or already-down face with no emitter and no charge reads as no shield event")
    void aDisabledOrDownFaceWithNoEmitterIsNoShieldEvent() {
        ShieldRegionState disabled = emptyFace(false, false, 0, List.of());
        ShieldRegionState down = emptyFace(true, true, 5, List.of());
        for (ShieldRegionState state : List.of(disabled, down)) {
            ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                    state, powerTuning(), curve(), 40, 500);
            assertEquals(ShieldImpactSeverity.NONE, outcome.severity(), state.toString());
            assertFalse(outcome.collapsedThisImpact());
            assertEquals(state, outcome.next(), "its countdown and flags are left as they were");
            assertEquals(20, outcome.overflowEnergy());
        }
    }

    @Test
    @DisplayName("reinforcement lowers absorbed and raises bypassed on the same hit")
    void reinforcementShiftsTheSplit() {
        ShieldRegionState reinforced = region(64.0, 64.0, 50.0).withReinforcement(1000);
        ShieldRegionState bare = region(64.0, 64.0, 50.0);
        ShieldImpactOutcome reinforcedOutcome = ShieldFrequencyMath.resolveImpact(
                reinforced, powerTuning(), curve(), 100, 500);
        ShieldImpactOutcome bareOutcome = ShieldFrequencyMath.resolveImpact(
                bare, powerTuning(), curve(), 100, 500);
        assertTrue(reinforcedOutcome.bypassedEnergy() < bareOutcome.bypassedEnergy());
        assertTrue(reinforcedOutcome.absorbedEnergy() > bareOutcome.absorbedEnergy());
    }

    @Test
    @DisplayName("an attacker frequency outside the fixed design range is refused")
    void attackerFrequencyOutOfRangeIsRefused() {
        ShieldRegionState state = region(64.0, 64.0, 50.0);
        assertThrows(IllegalArgumentException.class, () -> ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 0));
        assertThrows(IllegalArgumentException.class, () -> ShieldFrequencyMath.resolveImpact(
                state, powerTuning(), curve(), 40, 1001));
    }

}
