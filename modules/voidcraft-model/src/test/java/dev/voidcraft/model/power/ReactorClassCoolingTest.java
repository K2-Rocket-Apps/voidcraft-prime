package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271 closes Issue #241 for the light and capital reactor classes: each runs a profile under
 * which its whole declared output is coolable, so a core run flat out for as long as anyone likes
 * never reaches critical heat and never scrams itself. Every number is read from the shipped
 * tuning — {@link ReactorTuning#defaults()} and {@link PowerBlockRatings} — never copied, so a
 * rebalance that breaks the property fails here rather than on a live ship.
 *
 * <p>The standard class is deliberately not fixed by this issue, and the last test pins that: a
 * standard core keeps ADR-0017's warp-core profile, which still cannot shed its declared output.
 */
class ReactorClassCoolingTest {

    private static final int TICKS = 10_000;

    @Test
    @DisplayName("a light core at full declared output for 10,000 ticks never reaches critical heat")
    void lightCoreIsCoolableFlatOut() {
        assertCoolableFlatOut(ComponentGrade.LIGHT);
    }

    @Test
    @DisplayName("a capital core at full declared output for 10,000 ticks never reaches critical heat")
    void capitalCoreIsCoolableFlatOut() {
        assertCoolableFlatOut(ComponentGrade.CAPITAL);
    }

    private static void assertCoolableFlatOut(ComponentGrade grade) {
        ReactorTuning tuning = ReactorTuning.defaults();
        int declared = PowerBlockRatings.reactorCoreWatts(grade);
        ReactorProfile profile = tuning.profileFor(declared, grade);
        // The steady-state identity, from the profile itself: what one tick at full output makes
        // against what intact cooling removes.
        long heatIn = (long) declared * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick();
        assertTrue(heatIn <= profile.coolingRemovalPerTick(),
                grade + " makes " + heatIn + " heat a tick against " + profile.coolingRemovalPerTick() + " removed");

        ReactorState state = ReactorState.initialRunning(declared, profile);
        int hottest = 0;
        for (int tick = 0; tick < TICKS; tick++) {
            ReactorTick result = ReactorMath.tick(state, profile, declared, declared, false);
            assertFalse(result.autoScrammed(), grade + " scrammed at tick " + tick);
            assertTrue(result.alarmLevel() != ThermalAlarmLevel.CRITICAL
                            && result.alarmLevel() != ThermalAlarmLevel.DAMAGING,
                    grade + " reached " + result.alarmLevel() + " at tick " + tick);
            assertEquals(declared, result.requestedWatts(), "flat out means the whole declared output");
            state = result.next();
            hottest = Math.max(hottest, state.heat());
        }
        assertEquals(ReactorMode.RUNNING, state.mode());
        assertEquals(declared, state.ceilingWatts(), "it is still delivering everything it declares");
        assertTrue(hottest < profile.criticalHeat(), grade + " peaked at " + hottest);
        assertTrue(hottest < profile.warningHeat(), grade + " should not even warn, peaked at " + hottest);
        assertEquals(profile.coolantMax(), state.coolant(), "the loop never boiled");
    }

    @Test
    @DisplayName("light and capital cores run their own profiles whatever they declare; standard is unchanged")
    void profileSelection() {
        ReactorTuning tuning = ReactorTuning.defaults();
        for (int declared : new int[] {64, 384, 511, 512, 1024, 4096}) {
            assertSame(tuning.profileFor(declared), tuning.profileFor(declared, ComponentGrade.STANDARD));
            assertSame(tuning.lightCore(), tuning.profileFor(declared, ComponentGrade.LIGHT));
            assertSame(tuning.capitalCore(), tuning.profileFor(declared, ComponentGrade.CAPITAL));
        }
        assertEquals(ReactorTuning.lightCoreDefaults(), tuning.lightCore());
        assertEquals(ReactorTuning.capitalCoreDefaults(), tuning.capitalCore());
        // The class-less constructor every existing test uses keeps working and gets the shipped
        // class profiles.
        ReactorTuning strict =
                new ReactorTuning(tuning.auxiliary(), tuning.warpCore(), 512, 32, 64, 250, 1_000, 4, 8, 10);
        assertEquals(tuning, strict);
    }

    @Test
    @DisplayName("Issue #241 is not fixed for the standard class: a standard core still cannot shed its output")
    void standardWarpCoreIsUnchanged() {
        ReactorTuning tuning = ReactorTuning.defaults();
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.STANDARD);
        ReactorProfile profile = tuning.profileFor(declared, ComponentGrade.STANDARD);
        assertSame(tuning.warpCore(), profile);
        long heatIn = (long) declared * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick();
        assertTrue(heatIn > profile.coolingRemovalPerTick(),
                "if a later issue fixes #241 for the standard class, this pin moves with it");
    }
}
