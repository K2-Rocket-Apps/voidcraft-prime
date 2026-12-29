package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: reactor output ramps toward a bounded target, heat follows utilized watts through an
 * exact integer identity, coolant and cooling damage change removal, and the mode machine walks
 * scram, orderly shutdown, and restart without inventing energy.
 */
class ReactorMathTest {

    private static final ReactorProfile AUX = ReactorTuning.defaults().auxiliary();
    private static final int DECLARED = 64;

    @Test
    @DisplayName("a cold-start reactor runs at its declared ceiling with full coolant")
    void initialStateRunsAtDeclared() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX);
        assertEquals(ReactorMode.RUNNING, state.mode());
        assertEquals(DECLARED, state.ceilingWatts());
        assertEquals(AUX.coolantMax(), state.coolant());
        assertEquals(ReactorState.TARGET_AUTO, state.targetWatts());
    }

    @Test
    @DisplayName("external heat enters heatIn and the conservation identity still holds")
    void ambientHeatIsPartOfHeatIn() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX).withHeat(0);
        ReactorTick cold = ReactorMath.tick(state, AUX, DECLARED, 0, false);
        ReactorTick hot = ReactorMath.tick(state, AUX, DECLARED, 0, false, 40);
        assertEquals(cold.heatIn() + 40, hot.heatIn());
        assertTrue(hot.conservesHeat(state));
        assertTrue(hot.next().heat() > cold.next().heat());
        assertEquals(cold.heatIn(), ReactorMath.tick(state, AUX, DECLARED, 0, false, 0).heatIn());
    }

    @Test
    @DisplayName("auto target follows utilized load plus headroom, ramping down bounded")
    void autoTargetRampsDownTowardLoad() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX);
        ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, 8, false);
        assertEquals(8 + AUX.autoHeadroomWatts(), tick.requestedWatts());
        assertEquals(DECLARED - AUX.rampDownWattsPerTick(), tick.next().ceilingWatts());
    }

    @Test
    @DisplayName("a commanded target ramps up bounded per tick")
    void commandedTargetRampsUpBounded() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX)
                .withCeiling(8)
                .withTarget(DECLARED);
        ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, 8, false);
        assertEquals(DECLARED, tick.requestedWatts());
        assertEquals(8 + AUX.rampUpWattsPerTick(), tick.next().ceilingWatts());
    }

    @Test
    @DisplayName("the requested target never exceeds declared capacity")
    void requestedClampsToDeclared() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX).withTarget(500);
        ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, 60, false);
        assertEquals(DECLARED, tick.requestedWatts());
        assertEquals(DECLARED, tick.next().ceilingWatts());
    }

    @Test
    @DisplayName("scram zeroes the ceiling immediately and banks decay heat")
    void scramZeroesOutputAndBanksDecayHeat() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX).withCeiling(48);
        ReactorState scrammed = ReactorMath.scram(state, AUX);
        assertEquals(ReactorMode.SCRAMMED, scrammed.mode());
        assertEquals(0, scrammed.ceilingWatts());
        assertEquals(48 * AUX.decayHeatPermille() / 1000, scrammed.decayHeatPerTick());
    }

    @Test
    @DisplayName("decay heat keeps arriving after a scram and declines to zero")
    void decayHeatDeclinesAfterScram() {
        ReactorState state = ReactorMath.scram(
                ReactorState.initialRunning(DECLARED, AUX).withCoolingDamage(1000), AUX);
        int decay = state.decayHeatPerTick();
        assertTrue(decay > 0);
        ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, 0, false);
        assertEquals(decay, tick.heatIn());
        assertEquals(Math.max(0, decay - AUX.decayHeatDeclinePerTick()),
                tick.next().decayHeatPerTick());
    }

    @Test
    @DisplayName("orderly shutdown ramps to zero and then parks in SHUTDOWN")
    void orderlyShutdownRampsThenParks() {
        ReactorState state = ReactorMath.shutdown(
                ReactorState.initialRunning(DECLARED, AUX).withCeiling(AUX.rampDownWattsPerTick()));
        assertEquals(ReactorMode.SHUTTING_DOWN, state.mode());
        ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, 0, false);
        assertEquals(0, tick.next().ceilingWatts());
        assertEquals(ReactorMode.SHUTDOWN, tick.next().mode());
    }

    @Test
    @DisplayName("restart is blocked while heat is at or above the warning threshold")
    void restartBlockedWhileHot() {
        ReactorState hot = ReactorState.initialRunning(DECLARED, AUX)
                .withMode(ReactorMode.SHUTDOWN)
                .withCeiling(0)
                .withHeat(AUX.warningHeat());
        assertTrue(ReactorMath.restartBlocked(hot, AUX));
        assertFalse(ReactorMath.restartBlocked(hot.withHeat(AUX.warningHeat() - 1), AUX));
    }

    @Test
    @DisplayName("restart counts down and returns to RUNNING at zero ceiling")
    void restartCountsDownThenRuns() {
        ReactorState cold = ReactorState.initialRunning(DECLARED, AUX)
                .withMode(ReactorMode.SHUTDOWN)
                .withCeiling(0)
                .withHeat(0);
        ReactorState restarting = ReactorMath.restart(cold, AUX);
        assertEquals(ReactorMode.RESTARTING, restarting.mode());
        assertEquals(AUX.restartTicks(), restarting.restartTicksRemaining());
        ReactorState state = restarting;
        for (int i = 0; i < AUX.restartTicks(); i++) {
            assertEquals(ReactorMode.RESTARTING, state.mode());
            assertEquals(0, ReactorMath.tick(state, AUX, DECLARED, 0, false).requestedWatts());
            state = ReactorMath.tick(state, AUX, DECLARED, 0, false).next();
        }
        assertEquals(ReactorMode.RUNNING, state.mode());
        assertEquals(0, state.ceilingWatts());
    }

    @Test
    @DisplayName("heat conserves exactly: before + in == after + removed + flushed")
    void heatIdentityHoldsOnRandomFixtures() {
        Random random = new Random(1712L);
        for (int i = 0; i < 500; i++) {
            ReactorState state = ReactorState.initialRunning(DECLARED, AUX)
                    .withHeat(random.nextInt(1200))
                    .withCoolant(random.nextInt(AUX.coolantMax() + 1))
                    .withCoolingDamage(random.nextInt(1001));
            int utilized = random.nextInt(DECLARED + 1);
            boolean flush = random.nextBoolean();
            ReactorTick tick = ReactorMath.tick(state, AUX, DECLARED, utilized, flush);
            assertTrue(tick.conservesHeat(state),
                    "identity failed at fixture " + i + ": " + state + " -> " + tick);
        }
    }

    @Test
    @DisplayName("cooling damage reduces removal proportionally; total damage leaves passive only")
    void coolingDamageReducesRemoval() {
        ReactorState damaged = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(500)
                .withCoolingDamage(500);
        ReactorTick tick = ReactorMath.tick(damaged, AUX, DECLARED, 0, false);
        assertEquals(AUX.coolingRemovalPerTick() * 500 / 1000, tick.heatRemoved());
        ReactorTick dead = ReactorMath.tick(
                damaged.withCoolingDamage(1000), AUX, DECLARED, 0, false);
        assertEquals(AUX.passiveRemovalPerTick(), dead.heatRemoved());
    }

    @Test
    @DisplayName("exhausted coolant removes only passive heat")
    void exhaustedCoolantIsPassiveOnly() {
        ReactorState dry = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(500)
                .withCoolant(0);
        ReactorTick tick = ReactorMath.tick(dry, AUX, DECLARED, 0, false);
        assertEquals(AUX.passiveRemovalPerTick(), tick.heatRemoved());
    }

    @Test
    @DisplayName("coolant boils off above the warning threshold and regenerates below it")
    void coolantBoilsAboveWarningAndRegenerates() {
        ReactorState hot = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(AUX.warningHeat() + 400)
                .withCoolant(500)
                .withCoolingDamage(1000);
        ReactorTick tick = ReactorMath.tick(hot, AUX, DECLARED, 0, false);
        assertEquals(
                500 - AUX.coolantBoilPerTickAboveWarning() + AUX.coolantRegenPerTick(),
                tick.next().coolant());
        ReactorState cool = hot.withHeat(0).withCoolant(500);
        assertEquals(
                500 + AUX.coolantRegenPerTick(),
                ReactorMath.tick(cool, AUX, DECLARED, 0, false).next().coolant());
    }

    @Test
    @DisplayName("a flush removes a burst of heat and consumes coolant")
    void flushRemovesHeatAndConsumesCoolant() {
        ReactorState hot = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(500)
                .withCoolingDamage(1000);
        ReactorTick tick = ReactorMath.tick(hot, AUX, DECLARED, 0, true);
        assertTrue(tick.flushApplied());
        assertEquals(Math.min(AUX.flushHeatRemoval(), 500 + tick.heatIn() - tick.heatRemoved()),
                tick.heatFlushed());
        assertTrue(tick.next().coolant()
                <= AUX.coolantMax() - AUX.flushCoolantCost() + AUX.coolantRegenPerTick());
        assertTrue(tick.conservesHeat(hot));
    }

    @Test
    @DisplayName("a flush is refused when coolant is below its cost")
    void flushRefusedWithoutCoolant() {
        ReactorState dry = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(500)
                .withCoolant(AUX.flushCoolantCost() - 1);
        ReactorTick tick = ReactorMath.tick(dry, AUX, DECLARED, 0, true);
        assertFalse(tick.flushApplied());
        assertEquals(0, tick.heatFlushed());
    }

    @Test
    @DisplayName("reaching critical heat auto-scrams a protected running reactor")
    void criticalHeatAutoScrams() {
        ReactorState nearCritical = ReactorState.initialRunning(DECLARED, AUX)
                .withHeat(AUX.criticalHeat() - 1)
                .withCoolant(0);
        ReactorTick tick = ReactorMath.tick(nearCritical, AUX, DECLARED, DECLARED, false);
        assertTrue(tick.next().heat() >= AUX.criticalHeat());
        assertTrue(tick.autoScrammed());
        assertEquals(ReactorMode.SCRAMMED, tick.next().mode());
        assertEquals(0, tick.next().ceilingWatts());
    }

    @Test
    @DisplayName("alarm levels and causes name the dominant condition")
    void alarmLevelsAndCauses() {
        ReactorState state = ReactorState.initialRunning(DECLARED, AUX);
        assertEquals(ThermalAlarmLevel.NOMINAL,
                ReactorMath.alarmLevel(0, AUX));
        assertEquals(ThermalAlarmLevel.WARNING,
                ReactorMath.alarmLevel(AUX.warningHeat(), AUX));
        assertEquals(ThermalAlarmLevel.CRITICAL,
                ReactorMath.alarmLevel(AUX.criticalHeat(), AUX));
        assertEquals(ThermalAlarmLevel.DAMAGING,
                ReactorMath.alarmLevel(AUX.damageHeat(), AUX));
        assertEquals(ReactorAlarmCause.NONE,
                ReactorMath.alarmCause(state, ThermalAlarmLevel.NOMINAL, AUX));
        assertEquals(ReactorAlarmCause.THERMAL_DAMAGE,
                ReactorMath.alarmCause(state.withHeat(AUX.damageHeat()),
                        ThermalAlarmLevel.DAMAGING, AUX));
        assertEquals(ReactorAlarmCause.SCRAMMED,
                ReactorMath.alarmCause(ReactorMath.scram(state, AUX),
                        ThermalAlarmLevel.NOMINAL, AUX));
        assertEquals(ReactorAlarmCause.COOLANT_EXHAUSTED,
                ReactorMath.alarmCause(state.withCoolant(0), ThermalAlarmLevel.NOMINAL, AUX));
        assertEquals(ReactorAlarmCause.COOLING_DEGRADED,
                ReactorMath.alarmCause(state.withCoolingDamage(400),
                        ThermalAlarmLevel.NOMINAL, AUX));
    }

    @Test
    @DisplayName("merit order fills generators by node id up to each effective ceiling")
    void meritOrderFillsInNodeIdOrder() {
        Map<PowerNodeId, Integer> caps = new LinkedHashMap<>();
        caps.put(new PowerNodeId(2L), 50);
        caps.put(new PowerNodeId(1L), 30);
        Map<PowerNodeId, Integer> fill = ReactorMath.meritOrderUtilized(caps, 60);
        assertEquals(30, fill.get(new PowerNodeId(1L)));
        assertEquals(30, fill.get(new PowerNodeId(2L)));
        Map<PowerNodeId, Integer> overflow = ReactorMath.meritOrderUtilized(caps, 200);
        assertEquals(30, overflow.get(new PowerNodeId(1L)));
        assertEquals(50, overflow.get(new PowerNodeId(2L)));
    }

    @Test
    @DisplayName("every core is filled to its coolable line before any runs above it")
    void meritOrderFillsEveryCoreToItsCoolableLineFirst() {
        // A Strake's plant while her hull still streams in: the first core's ceiling has ramped, the others' not yet.
        Map<PowerNodeId, Integer> caps = new LinkedHashMap<>();
        caps.put(new PowerNodeId(1L), 992);
        caps.put(new PowerNodeId(2L), 224);
        caps.put(new PowerNodeId(3L), 224);
        Map<PowerNodeId, Integer> coolable = Map.of(new PowerNodeId(1L), 528, new PowerNodeId(2L), 528,
                new PowerNodeId(3L), 528);
        Map<PowerNodeId, Integer> within = ReactorMath.meritOrderUtilized(caps, coolable, 900);
        assertEquals(528, within.get(new PowerNodeId(1L)), "the first core stops at its line while others have room");
        assertEquals(224, within.get(new PowerNodeId(2L)));
        assertEquals(148, within.get(new PowerNodeId(3L)));
        Map<PowerNodeId, Integer> above = ReactorMath.meritOrderUtilized(caps, coolable, 1_100);
        assertEquals(652, above.get(new PowerNodeId(1L)), "only what no core can take within its line goes above it");
        assertEquals(224, above.get(new PowerNodeId(2L)));
        assertEquals(224, above.get(new PowerNodeId(3L)));
        Map<PowerNodeId, Integer> full = ReactorMath.meritOrderUtilized(caps, coolable, 5_000);
        assertEquals(992, full.get(new PowerNodeId(1L)), "never above a core's ceiling");
    }

    @Test
    @DisplayName("a core's line this tick is what its cooling still removes, less its idle and decay heat")
    void coolableLineFollowsTheCoolingTheCoreStillHas() {
        // Auxiliary: removes 24 a tick, idles at 1, 50 heat per 100 W, passive floor 2.
        ReactorState intact = ReactorState.initialRunning(DECLARED, AUX).withHeat(0);
        assertEquals(AUX.coolableWatts(), ReactorMath.coolableWatts(intact, AUX), "intact: the profile's line");
        assertEquals(46, ReactorMath.coolableWatts(intact, AUX));
        assertEquals(22, ReactorMath.coolableWatts(intact.withCoolingDamage(500), AUX), "(12 - 1) * 100 / 50");
        assertEquals(2, ReactorMath.coolableWatts(intact.withCoolant(0), AUX), "passive floor: (2 - 1) * 100 / 50");
        ReactorState decaying = new ReactorState(ReactorMode.RUNNING, 0, ReactorState.TARGET_AUTO, 0,
                AUX.coolantMax(), 0, 7, 0);
        assertEquals(32, ReactorMath.coolableWatts(decaying, AUX), "(24 - 1 - 7) * 100 / 50");
        ReactorState held = decaying.withCoolingDamage(1000).withCoolant(0);
        assertEquals(0, ReactorMath.coolableWatts(held, AUX), "never negative");
        // The line it is given is the line it holds: a tick at exactly that output gains no heat.
        ReactorState damaged = intact.withCoolingDamage(500).withCeiling(DECLARED);
        ReactorTick atLine = ReactorMath.tick(damaged, AUX, DECLARED, 22, false);
        assertEquals(0, atLine.next().heat(), atLine.toString());
        ReactorTick above = ReactorMath.tick(damaged, AUX, DECLARED, 24, false);
        assertTrue(above.next().heat() > 0, above.toString());
    }

    @Test
    @DisplayName("the warp-core profile is selected at the declared-capacity threshold")
    void profileSelectionByDeclaredCapacity() {
        ReactorTuning tuning = ReactorTuning.defaults();
        assertEquals(tuning.auxiliary(),
                tuning.profileFor(tuning.warpCoreThresholdWatts() - 1));
        assertEquals(tuning.warpCore(),
                tuning.profileFor(tuning.warpCoreThresholdWatts()));
    }
}
