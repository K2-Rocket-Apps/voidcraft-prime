package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldPowerMathTest {

    /** Fast-threshold tuning: two emitters give 64 nominal, overcharge to 150 percent. */
    private static ShieldTuning tuning() {
        return new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
    }

    private static ShieldRegionState cold() {
        return new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of());
    }

    @Test
    @DisplayName("delivered watts fill base charge before overcharge and conserve exactly")
    void deliveredWattsFillBaseChargeFirst() {
        ShieldRegionState state = cold().withOverchargeTarget(1500);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 2, 16, 16);
        assertEquals(16, tick.rechargeStored());
        assertEquals(0, tick.overchargeStored());
        assertEquals(16.0, tick.next().charge());
        assertEquals(0, tick.vented());
        assertTrue(tick.conservesEnergy(state));
        assertTrue(tick.conservesHeat(state));
        assertEquals(0, tick.unmetDemandWatts());
    }

    @Test
    @DisplayName("a full region spills delivered watts into overcharge up to the commanded target")
    void fullRegionStoresOvercharge() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 64.0, true, false, 0.0, List.of())
                .withOverchargeTarget(1500);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 2, 16, 16);
        assertEquals(0, tick.rechargeStored());
        assertEquals(16, tick.overchargeStored());
        assertEquals(16, tick.next().overcharge());
        assertTrue(tick.conservesEnergy(state));
    }

    @Test
    @DisplayName("the commanded overcharge target is clamped to the configured maximum")
    void overchargeTargetClampedToConfiguredMaximum() {
        assertEquals(32, ShieldPowerMath.allowedOvercharge(tuning(), 64, 1500));
        assertEquals(32, ShieldPowerMath.allowedOvercharge(tuning(), 64, 9000));
        assertEquals(0, ShieldPowerMath.allowedOvercharge(tuning(), 64, 1000));
    }

    @Test
    @DisplayName("demand asks for the remaining charge and overcharge, capped by emitter rate")
    void demandCappedByEmitterRate() {
        ShieldRegionState state = cold().withOverchargeTarget(1500);
        assertEquals(16, ShieldPowerMath.demand(state, tuning(), 2));
        ShieldRegionState nearlyFull = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 61.0, true, false, 0.0, List.of());
        assertEquals(3, ShieldPowerMath.demand(nearlyFull, tuning(), 2));
    }

    @Test
    @DisplayName("ADR-0098: the shields' factor scales the emitters' rate, still capped by what the region needs")
    void demandScalesWithTheShieldsFactor() {
        ShieldRegionState state = cold().withOverchargeTarget(1500);
        ShieldEmitterSupport two = ShieldEmitterSupport.standard(2);
        assertEquals(16, ShieldPowerMath.demand(state, tuning(), two, 1.0), "balanced is exactly as before");
        assertEquals(32, ShieldPowerMath.demand(state, tuning(), two, 2.0), "eight pips: twice the rate");
        assertEquals(8, ShieldPowerMath.demand(state, tuning(), two, 0.5), "two pips: half");
        ShieldRegionState nearlyFull = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 61.0, true, false, 0.0, List.of());
        assertEquals(3, ShieldPowerMath.demand(nearlyFull, tuning(), two, 2.0), "never more than it needs");
    }

    @Test
    @DisplayName("a disabled, collapsed, tripped, or emitterless region demands nothing")
    void unavailableRegionsDemandNothing() {
        ShieldTuning tuning = tuning();
        ShieldRegionState disabled = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, false, false, 0.0, List.of());
        assertEquals(0, ShieldPowerMath.demand(disabled, tuning, 2));
        ShieldRegionState collapsed = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, true, 0.0, List.of(),
                0, 0, 0, 0, 4, 1000);
        assertEquals(0, ShieldPowerMath.demand(collapsed, tuning, 2));
        ShieldRegionState tripped = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of(),
                0, 0, 0, 3, 0, 1000);
        assertEquals(0, ShieldPowerMath.demand(tripped, tuning, 2));
        assertEquals(0, ShieldPowerMath.demand(cold(), tuning, 0));
    }

    @Test
    @DisplayName("losing every emitter vents overcharge and decays charge at the tuned rate")
    void emitterLossDecaysCharge() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 10.0, true, false, 0.0, List.of(),
                0, 8, 0, 0, 0, 1500);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 0, 0, 0);
        assertEquals(0, tick.next().overcharge(), "an unsupported field cannot hold overcharge");
        assertEquals(6.0, tick.next().charge(), "charge decays by exactly the tuned 4 per tick");
        assertEquals(64.0, tick.next().capacity(),
                "last-known capacity is retained so the decay is gradual, not a one-tick vent");
        assertEquals(12, tick.vented(), "8 vented overcharge plus 4 decayed watt-ticks");
        assertTrue(tick.conservesEnergy(state));
        assertEquals(ThermalAlarmLevel.WARNING, tick.alarmLevel());
        assertEquals(ShieldAlarmCause.NO_EMITTERS, tick.alarmCause());

        ShieldRegionState draining = tick.next();
        for (int i = 0; i < 2; i++) {
            draining = ShieldPowerMath.tick(draining, tuning(), 0, 0, 0).next();
        }
        assertEquals(0.0, draining.charge(), "the tuned rate drains the rest in two more ticks");
    }

    @Test
    @DisplayName("recharge and held overcharge produce heat that conserves exactly")
    void heatFollowsRechargeAndOvercharge() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 64.0, true, false, 0.0, List.of(),
                0, 20, 0, 0, 0, 1500);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 2, 0, 0);
        // Hold heat: 20 overcharge at 100 permille = 2; removal = 2 passive + 2 emitters = 4.
        assertEquals(2, tick.heatIn());
        assertEquals(2, tick.heatRemoved());
        assertEquals(0, tick.next().heat());
        assertTrue(tick.conservesHeat(state));
    }

    @Test
    @DisplayName("held overcharge accumulates stress and a protected region trips at the threshold")
    void overchargeStressTripsProtectedRegion() {
        ShieldTuning tuning = tuning();
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 64.0, true, false, 0.0, List.of(),
                0, 32, 0, 0, 0, 1500);
        int ticksToTrip = 0;
        ShieldQuadrantTick tick = null;
        while (ticksToTrip < 200) {
            tick = ShieldPowerMath.tick(state, tuning, 2, 0, 0);
            ticksToTrip++;
            if (tick.trippedThisTick()) {
                break;
            }
            state = tick.next();
        }
        assertTrue(tick.trippedThisTick(), "the region should trip within 200 ticks");
        // 32 of 64 nominal = 500 permille; gain 50 stress per tick; threshold 60 → tick 2.
        assertEquals(2, ticksToTrip);
        assertEquals(0, tick.next().overcharge());
        assertEquals(tuning.tripCooldownTicks(), tick.next().tripTicksRemaining());
        assertTrue(tick.conservesEnergy(state));
    }

    @Test
    @DisplayName("with protection disabled, stress reaches the collapse threshold and collapses")
    void unprotectedOverchargeCollapses() {
        ShieldTuning unprotected = new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, false,
                500, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 64.0, true, false, 0.0, List.of(),
                0, 32, 0, 0, 0, 1500);
        ShieldQuadrantTick tick = null;
        for (int i = 0; i < 200 && (tick == null || !tick.collapsedThisTick()); i++) {
            tick = ShieldPowerMath.tick(state, unprotected, 2, 0, 0);
            if (!tick.collapsedThisTick()) {
                state = tick.next();
            }
        }
        assertTrue(tick.collapsedThisTick(), "the region should collapse within 200 ticks");
        assertTrue(tick.next().collapsed());
        assertEquals(0.0, tick.next().charge());
        assertEquals(0, tick.next().overcharge());
        assertEquals(unprotected.collapseRecoveryTicks(), tick.next().recoveryTicksRemaining());
        assertTrue(tick.conservesEnergy(state));
    }

    @Test
    @DisplayName("heat at the trip threshold trips, at the collapse threshold collapses and damages")
    void heatThresholdsTripAndCollapse() {
        ShieldTuning tuning = tuning();
        ShieldRegionState hot = cold().withHeat(45);
        ShieldQuadrantTick tripped = ShieldPowerMath.tick(hot, tuning, 2, 0, 0);
        assertTrue(tripped.trippedThisTick());
        assertEquals(ThermalAlarmLevel.CRITICAL, tripped.alarmLevel());
        assertEquals(ShieldAlarmCause.HEAT, tripped.alarmCause());

        ShieldRegionState burning = cold().withHeat(70);
        ShieldQuadrantTick collapsed = ShieldPowerMath.tick(burning, tuning, 2, 0, 0);
        assertTrue(collapsed.collapsedThisTick());
        assertTrue(collapsed.damagingTick());
        assertEquals(ThermalAlarmLevel.DAMAGING, collapsed.alarmLevel());
    }

    @Test
    @DisplayName("a collapsed region recovers only after its countdown and once cool")
    void collapsedRegionRecoversWhenCoolAndElapsed() {
        ShieldTuning tuning = tuning();
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, true, 0.0, List.of(),
                0, 0, 0, 0, 3, 1000);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning, 2, 0, 0);
        assertFalse(tick.recoveredThisTick());
        tick = ShieldPowerMath.tick(tick.next(), tuning, 2, 0, 0);
        assertFalse(tick.recoveredThisTick());
        tick = ShieldPowerMath.tick(tick.next(), tuning, 2, 0, 0);
        assertTrue(tick.recoveredThisTick());
        assertFalse(tick.next().collapsed());
        assertEquals(0, tick.next().recoveryTicksRemaining());
    }

    @Test
    @DisplayName("a hot collapsed region holds at zero countdown until it cools")
    void hotCollapsedRegionWaitsToRecover() {
        ShieldTuning tuning = tuning();
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, true, 0.0, List.of(),
                30, 0, 0, 0, 1, 1000);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning, 2, 0, 0);
        assertFalse(tick.recoveredThisTick(), "still at warning heat");
        assertTrue(tick.next().collapsed());
        ShieldRegionState cool = tick.next().withHeat(0);
        ShieldQuadrantTick recovered = ShieldPowerMath.tick(cool, tuning, 2, 0, 0);
        assertTrue(recovered.recoveredThisTick());
    }

    @Test
    @DisplayName("a tripped region refuses delivered energy for its whole cooldown, then accepts")
    void trippedRegionRefusesEnergyDuringCooldown() {
        ShieldTuning tuning = tuning();
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of(),
                0, 0, 0, 2, 0, 1000);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning, 2, 8, 0);
        assertEquals(0, tick.rechargeStored());
        assertEquals(8, tick.vented());
        assertTrue(tick.conservesEnergy(state));
        tick = ShieldPowerMath.tick(tick.next(), tuning, 2, 8, 0);
        assertEquals(8, tick.rechargeStored());
    }

    @Test
    @DisplayName("stress decays while no overcharge is held")
    void stressDecaysWithoutOvercharge() {
        ShieldRegionState state = new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of(),
                0, 0, 25, 0, 0, 1000);
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 2, 0, 0);
        assertEquals(15, tick.next().overchargeStress());
    }

    @Test
    @DisplayName("power starvation is reported as unmet demand")
    void starvationReportsUnmetDemand() {
        ShieldRegionState state = cold();
        ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning(), 2, 3, 16);
        assertEquals(13, tick.unmetDemandWatts());
        assertEquals(3, tick.rechargeStored());
    }

    @Test
    @DisplayName("negative inputs and malformed states are refused")
    void refusesNegativeInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> ShieldPowerMath.tick(cold(), tuning(), -1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ShieldPowerMath.tick(cold(), tuning(), 1, -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ShieldPowerMath.allowedOvercharge(tuning(), 64, 999));
        assertThrows(IllegalArgumentException.class, () -> new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of(),
                -1, 0, 0, 0, 0, 1000));
        assertThrows(IllegalArgumentException.class, () -> new ShieldRegionState(
                ShieldRegion.FORWARD, 64.0, 0.0, true, false, 0.0, List.of(),
                0, 0, 0, 0, 3, 1000));
    }

    @Test
    @DisplayName("tuning validation enforces threshold ordering")
    void tuningValidatesOrdering() {
        assertThrows(IllegalArgumentException.class, () -> new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 40, 40, 60, true,
                500, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8));
        assertThrows(IllegalArgumentException.class, () -> new ShieldTuning(
                32, 8, 999, 25, 100, 2, 1, 20, 40, 60, true,
                500, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8));
        assertThrows(IllegalArgumentException.class, () -> new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                500, 5, 10, 120, 120, 5, 8, 4, 2, 10, 6, 8));
    }

    @Test
    @DisplayName("a long recharge-overcharge-trip-recover cycle conserves energy at every tick")
    void longCycleConservesEveryTick() {
        ShieldTuning tuning = tuning();
        ShieldRegionState state = cold().withOverchargeTarget(1500);
        for (int i = 0; i < 500; i++) {
            int demand = ShieldPowerMath.demand(state, tuning, 2);
            int delivered = Math.min(demand, 12);
            ShieldQuadrantTick tick = ShieldPowerMath.tick(state, tuning, 2, delivered, demand);
            assertTrue(tick.conservesEnergy(state), "energy identity failed at tick " + i);
            assertTrue(tick.conservesHeat(state), "heat identity failed at tick " + i);
            state = tick.next();
        }
    }
}
