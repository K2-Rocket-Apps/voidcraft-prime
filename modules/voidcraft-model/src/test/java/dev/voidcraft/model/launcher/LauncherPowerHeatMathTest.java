package dev.voidcraft.model.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class LauncherPowerHeatMathTest {

    private final LauncherTuning tuning = LauncherTuning.missileRackDefaults();

    @Test
    void demandIsLaunchPowerWhenReadyAndZeroOnCooldown() {
        assertEquals(tuning.launchPowerWatts(), LauncherPowerHeatMath.demand(LauncherState.initial(), tuning));
        LauncherState onCooldown = new LauncherState(0, 5, ThermalAlarmLevel.NOMINAL);
        assertEquals(0, LauncherPowerHeatMath.demand(onCooldown, tuning));
    }

    @Test
    void demandIsZeroWhenOverheatedEvenOffCooldown() {
        LauncherState critical = new LauncherState(tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL);
        assertEquals(0, LauncherPowerHeatMath.demand(critical, tuning));
        LauncherState damaging = new LauncherState(tuning.damagingHeat(), 0, ThermalAlarmLevel.DAMAGING);
        assertEquals(0, LauncherPowerHeatMath.demand(damaging, tuning));
    }

    @Test
    void chargeTickCoolsPassivelyAndDecrementsCooldown() {
        LauncherState hot = new LauncherState(30, 5, ThermalAlarmLevel.WARNING);
        LauncherTickResult result = LauncherPowerHeatMath.chargeTick(hot, tuning, 0);
        assertEquals(30 - tuning.passiveCoolingPerTick(), result.next().heat());
        assertEquals(4, result.next().cooldownRemainingTicks());
    }

    @Test
    void heatNeverGoesNegative() {
        // A local tuning with cooling well above the starting heat, decoupled from
        // LauncherTuning.missileRackDefaults()'s own balance numbers, so this clamp test never
        // silently stops exercising the clamp if the shipped defaults' cooling rate changes.
        LauncherTuning coolsFast = new LauncherTuning(20, 20, 40, 100, 50, 80, 110, 5000, 200);
        LauncherState coolWarm = new LauncherState(2, 0, ThermalAlarmLevel.NOMINAL);
        LauncherTickResult result = LauncherPowerHeatMath.chargeTick(coolWarm, coolsFast, 0);
        assertEquals(0, result.next().heat());
    }

    @Test
    void alarmLevelIsWarningAtWarningThreshold() {
        LauncherState atWarning = new LauncherState(
                tuning.warningHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.NOMINAL);
        LauncherTickResult result = LauncherPowerHeatMath.chargeTick(atWarning, tuning, 0);
        assertEquals(ThermalAlarmLevel.WARNING, result.next().alarmLevel());
    }

    @Test
    void damagingTickTrueOnlyAtOrAboveDamagingHeat() {
        LauncherState atThreshold = new LauncherState(
                tuning.damagingHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.CRITICAL);
        LauncherTickResult result = LauncherPowerHeatMath.chargeTick(atThreshold, tuning, 0);
        assertTrue(result.damagingTick());
        LauncherTickResult cool = LauncherPowerHeatMath.chargeTick(LauncherState.initial(), tuning, 0);
        assertFalse(cool.damagingTick());
    }

    @Test
    void launchRefusesOnCooldown() {
        LauncherState onCooldown = new LauncherState(0, 3, ThermalAlarmLevel.NOMINAL);
        LauncherResult<LauncherState> result = LauncherPowerHeatMath.launch(onCooldown, tuning);
        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.ON_COOLDOWN, result.fault().orElseThrow().code());
    }

    @Test
    void launchRefusesWhenOverheated() {
        LauncherState overheated = new LauncherState(tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL);
        LauncherResult<LauncherState> result = LauncherPowerHeatMath.launch(overheated, tuning);
        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.OVERHEATED, result.fault().orElseThrow().code());
    }

    @Test
    void launchAddsHeatAndSetsCooldown() {
        LauncherState ready = served(LauncherState.initial(), tuning.launchPowerWatts());
        LauncherState launched = LauncherPowerHeatMath.launch(ready, tuning).orElseThrow();
        assertEquals(tuning.heatPerLaunch(), launched.heat());
        assertEquals(tuning.cooldownTicks(), launched.cooldownRemainingTicks());
        assertFalse(launched.powered(), "a launch spends the power the tube was served");
    }

    @Test
    void aTubeServedNothingIsRefusedUnpowered() {
        // Issue #239: a tube on a network with no generation, or isolated by a breaker.
        LauncherState unserved = served(LauncherState.initial(), 0);
        assertFalse(unserved.powered());
        LauncherResult<LauncherState> result = LauncherPowerHeatMath.launch(unserved, tuning);
        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.UNPOWERED, result.fault().orElseThrow().code());
    }

    @Test
    void aTubeServedPartOfItsDemandIsRefusedUnpowered() {
        LauncherState part = served(LauncherState.initial(), tuning.launchPowerWatts() - 1);
        assertFalse(part.powered());
        assertEquals(LauncherFaultCode.UNPOWERED,
                LauncherPowerHeatMath.launch(part, tuning).fault().orElseThrow().code());
    }

    @Test
    void aTubeServedAllOfItsDemandLaunches() {
        LauncherState full = served(LauncherState.initial(), tuning.launchPowerWatts());
        assertTrue(full.powered());
        assertTrue(LauncherPowerHeatMath.launch(full, tuning).isAvailable());
    }

    @Test
    void aFreshTubeHasNotBeenServedYet() {
        assertFalse(LauncherState.initial().powered());
        assertEquals(LauncherFaultCode.UNPOWERED,
                LauncherPowerHeatMath.launch(LauncherState.initial(), tuning).fault().orElseThrow().code());
    }

    @Test
    void aTubeComingOffItsCycleMustBeServedOnceMoreBeforeItLaunches() {
        // On the tick its cooldown runs out it asked for nothing, so nothing it was served counts.
        LauncherState lastCycleTick = new LauncherState(0, 1, ThermalAlarmLevel.NOMINAL, true);
        LauncherState offCycle = LauncherPowerHeatMath.chargeTick(lastCycleTick, tuning, 0).next();
        assertEquals(0, offCycle.cooldownRemainingTicks());
        assertFalse(offCycle.powered());
        assertEquals(LauncherFaultCode.UNPOWERED,
                LauncherPowerHeatMath.launch(offCycle, tuning).fault().orElseThrow().code());
        assertTrue(LauncherPowerHeatMath.launch(served(offCycle, tuning.launchPowerWatts()), tuning).isAvailable());
    }

    @Test
    void cooldownAndHeatAreReportedBeforePower() {
        // The same order WeaponPowerHeatMath.fire checks: cooldown, heat, then energy.
        LauncherState cycling = new LauncherState(0, 3, ThermalAlarmLevel.NOMINAL, false);
        assertEquals(LauncherFaultCode.ON_COOLDOWN,
                LauncherPowerHeatMath.launch(cycling, tuning).fault().orElseThrow().code());
        LauncherState hot = new LauncherState(tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL, false);
        assertEquals(LauncherFaultCode.OVERHEATED,
                LauncherPowerHeatMath.launch(hot, tuning).fault().orElseThrow().code());
    }

    /** One tick in which the tube asked for its demand and was served {@code watts}. */
    private LauncherState served(LauncherState state, int watts) {
        return LauncherPowerHeatMath.chargeTick(state, tuning, watts).next();
    }

    @Test
    void sustainedLegalMissileRackFireEscalatesToWarningThenSelfLimitsAtCritical() {
        // Reachability regression: launching at the maximum legal cadence (once every
        // cooldownTicks) must actually escalate the alarm level through real heat math, not just
        // via a hand-constructed LauncherState — otherwise "heat" is dead weight the tuning can
        // never expose. Mirrors WeaponPowerHeatMathTest's beam reachability test.
        SustainedLaunchOutcome outcome =
                launchAtMaxLegalCadenceUntilRefused(LauncherTuning.missileRackDefaults(), 50);
        assertTrue(outcome.reachedWarning(), "sustained legal fire must reach WARNING at some point");
        assertTrue(outcome.eventuallyRefused(), "sustained legal fire must eventually self-limit on heat");
        assertEquals(LauncherFaultCode.OVERHEATED, outcome.refusalCode());
    }

    @Test
    void sustainedLegalTorpedoTubeFireEventuallyDamagesTheLauncherItself() {
        SustainedLaunchOutcome outcome =
                launchAtMaxLegalCadenceUntilRefused(LauncherTuning.torpedoTubeDefaults(), 50);
        assertTrue(outcome.reachedDamaging(),
                "sustained legal torpedo tube fire must reach DAMAGING through real heat math at some point, "
                        + "proving overheat self-damage is reachable through legitimate cadence, not just a "
                        + "hand-constructed LauncherState");
    }

    /**
     * Simulates launching exactly as often as legally allowed — one launch the instant cooldown
     * clears — for up to {@code maxCycles} launches, cooling for the full {@code cooldownTicks}
     * between each. Mirrors WeaponPowerHeatMathTest's fireAtMaxLegalCadenceUntilRefused.
     */
    private static SustainedLaunchOutcome launchAtMaxLegalCadenceUntilRefused(LauncherTuning tuning, int maxCycles) {
        // Served its launch power before the first launch (Issue #239), as every cycle below is.
        LauncherState state = LauncherPowerHeatMath.chargeTick(
                LauncherState.initial(), tuning, tuning.launchPowerWatts()).next();
        boolean reachedWarning = false;
        boolean reachedDamaging = false;
        for (int cycle = 0; cycle < maxCycles; cycle++) {
            LauncherResult<LauncherState> launched = LauncherPowerHeatMath.launch(state, tuning);
            if (!launched.isAvailable()) {
                return new SustainedLaunchOutcome(
                        reachedWarning, reachedDamaging, true, launched.fault().orElseThrow().code());
            }
            state = launched.orElseThrow();
            reachedWarning |= state.alarmLevel() != ThermalAlarmLevel.NOMINAL;
            reachedDamaging |= state.alarmLevel() == ThermalAlarmLevel.DAMAGING;
            state = new LauncherState(state.heat(), 0, state.alarmLevel());
            for (int tick = 0; tick < tuning.cooldownTicks(); tick++) {
                // Served whatever it asks for, so heat is the only thing that can refuse it.
                state = LauncherPowerHeatMath.chargeTick(state, tuning, LauncherPowerHeatMath.demand(state, tuning))
                        .next();
            }
        }
        return new SustainedLaunchOutcome(reachedWarning, reachedDamaging, false, null);
    }

    private record SustainedLaunchOutcome(
            boolean reachedWarning, boolean reachedDamaging, boolean eventuallyRefused,
            LauncherFaultCode refusalCode) {
    }
}
