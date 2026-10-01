package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271: {@link ShieldPowerMath} scales by summed emitter weight over 1000 rather than by an
 * emitter count, which must reproduce the count's integers exactly for standard emitters.
 */
class ShieldEmitterWeightTest {

    /** Fast-threshold tuning, the one {@code ShieldPowerMathTest} uses. */
    private static ShieldTuning tuning() {
        return new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
    }

    private static ShieldRegionState region(double capacity, double charge, int heat, int target) {
        return new ShieldRegionState(ShieldRegion.FORWARD, capacity, charge, true, false, 0.0, List.of())
                .withHeat(heat)
                .withOverchargeTarget(target);
    }

    private static List<ComponentGrade> standard(int n) {
        return Collections.nCopies(n, ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("n standard emitters weigh exactly 1000n and behave exactly as the count n did")
    void standardRegionsReproduceTheCountExactly() {
        Random random = new Random(271L);
        for (ShieldTuning tuning : List.of(tuning(), ShieldTuning.defaults(), ShieldTuning.issue21Reference())) {
            for (int n = 0; n <= 12; n++) {
                ShieldEmitterSupport support = ShieldEmitterSupport.of(standard(n));
                assertEquals(ShieldEmitterSupport.standard(n), support);
                assertEquals(1000L * n, support.weightPermille());
                assertEquals(Math.multiplyExact(tuning.perEmitterCapacityWattTicks(), n),
                        ShieldPowerMath.nominalCapacity(tuning, support));
                for (int trial = 0; trial < 50; trial++) {
                    int nominal = tuning.perEmitterCapacityWattTicks() * n;
                    double charge = random.nextInt(nominal + 1);
                    int target = 1000 + random.nextInt(tuning.maxOverchargePermille() - 999);
                    ShieldRegionState state = region(Math.max(1, nominal), charge, random.nextInt(80), target);
                    assertEquals(ShieldPowerMath.demand(state, tuning, n),
                            ShieldPowerMath.demand(state, tuning, support));
                    int delivered = random.nextInt(4 * tuning.perEmitterRechargeWatts() * (n + 1));
                    ShieldQuadrantTick byCount = ShieldPowerMath.tick(state, tuning, n, delivered, delivered);
                    ShieldQuadrantTick byWeight = ShieldPowerMath.tick(state, tuning, support, delivered, delivered);
                    assertEquals(byCount, byWeight, "n=" + n + " trial=" + trial);
                }
            }
        }
    }

    @Test
    @DisplayName("a capital emitter adds four standard emitters' capacity, recharge and cooling; a light one half")
    void classWeights() {
        ShieldTuning tuning = tuning();
        ShieldEmitterSupport capital = ShieldEmitterSupport.of(List.of(ComponentGrade.CAPITAL));
        ShieldEmitterSupport light = ShieldEmitterSupport.of(List.of(ComponentGrade.LIGHT));
        assertEquals(ShieldPowerMath.nominalCapacity(tuning, 4), ShieldPowerMath.nominalCapacity(tuning, capital));
        assertEquals(tuning.perEmitterCapacityWattTicks() / 2, ShieldPowerMath.nominalCapacity(tuning, light));
        assertEquals(1, capital.operationalEmitters(), "the count is still a count");

        ShieldRegionState empty = region(128, 0, 0, 1000);
        assertEquals(ShieldPowerMath.demand(empty, tuning, 4), ShieldPowerMath.demand(empty, tuning, capital),
                "recharge rate scales with weight");
        ShieldRegionState hot = region(128, 128, 50, 1000);
        ShieldQuadrantTick cooled = ShieldPowerMath.tick(hot, tuning, capital, 0, 0);
        assertEquals(tuning.passiveHeatRemovalPerTick() + 4 * tuning.emitterCoolingPerTick(), cooled.heatRemoved());
    }

    @Test
    @DisplayName("a region of light emitters alone cannot overcharge, however many there are")
    void lightOnlyRegionsCannotOvercharge() {
        ShieldTuning tuning = tuning();
        List<ComponentGrade> grades = new ArrayList<>(Collections.nCopies(8, ComponentGrade.LIGHT));
        ShieldEmitterSupport lights = ShieldEmitterSupport.of(grades);
        assertFalse(lights.overchargeCapable());
        int nominal = ShieldPowerMath.nominalCapacity(tuning, lights);
        ShieldRegionState full = region(nominal, nominal, 0, 1500);
        assertEquals(0, ShieldPowerMath.demand(full, tuning, lights), "a full light region asks for nothing more");
        ShieldQuadrantTick tick = ShieldPowerMath.tick(full, tuning, lights, 40, 40);
        assertEquals(0, tick.overchargeStored());
        assertEquals(0, tick.next().overcharge());
        assertEquals(40, tick.vented(), "watts it cannot hold are vented, not stored");
        assertTrue(tick.conservesEnergy(full));

        grades.add(ComponentGrade.STANDARD);
        ShieldEmitterSupport mixed = ShieldEmitterSupport.of(grades);
        assertTrue(mixed.overchargeCapable(), "one emitter that can hold an overcharge lets the region");
        int mixedNominal = ShieldPowerMath.nominalCapacity(tuning, mixed);
        ShieldQuadrantTick overcharged =
                ShieldPowerMath.tick(region(mixedNominal, mixedNominal, 0, 1500), tuning, mixed, 16, 16);
        assertEquals(16, overcharged.overchargeStored());

        // A region that loses its last overcharge-capable emitter vents the overcharge it held.
        ShieldRegionState holding = overcharged.next();
        ShieldQuadrantTick lost = ShieldPowerMath.tick(holding, tuning, lights, 0, 0);
        assertEquals(0, lost.next().overcharge());
        assertTrue(lost.conservesEnergy(holding));
    }

    @Test
    @DisplayName("mixed weights floor, and the support record refuses inconsistent input")
    void mixedWeightsFloorAndInputIsChecked() {
        ShieldTuning tuning = new ShieldTuning(
                33, 9, 1500, 25, 100, 2, 3, 20, 40, 60, true,
                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
        ShieldEmitterSupport one = ShieldEmitterSupport.of(List.of(ComponentGrade.LIGHT));
        assertEquals(16, ShieldPowerMath.nominalCapacity(tuning, one), "33 * 500 / 1000 floors to 16");
        assertEquals(500, ShieldEmitterSupport.weightPermille(ComponentGrade.LIGHT));
        assertEquals(1000, ShieldEmitterSupport.weightPermille(ComponentGrade.STANDARD));
        assertEquals(4000, ShieldEmitterSupport.weightPermille(ComponentGrade.CAPITAL));
        assertEquals(ShieldEmitterSupport.NONE, ShieldEmitterSupport.of(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ShieldEmitterSupport(1, 0L, true));
        assertThrows(IllegalArgumentException.class, () -> new ShieldEmitterSupport(0, 1000L, false));
        assertThrows(IllegalArgumentException.class, () -> new ShieldEmitterSupport(0, 0L, true));
        assertThrows(IllegalArgumentException.class, () -> new ShieldEmitterSupport(-1, 0L, false));
        assertThrows(IllegalArgumentException.class, () -> ShieldEmitterSupport.standard(-1));
    }

    @Test
    @DisplayName("at the stated exactness bound nominal capacity and its overcharge headroom each fit an int")
    void exactnessBound() {
        ShieldTuning tuning = new ShieldTuning(
                ShieldTuning.MAX_PER_EMITTER_CAPACITY, 8, ShieldTuning.MAX_OVERCHARGE_PERMILLE_BOUND, 25, 100, 2, 1,
                20, 40, 60, true, 100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
        ShieldEmitterSupport bound = new ShieldEmitterSupport(
                1024, ShieldEmitterSupport.EXACT_WEIGHT_PERMILLE_BOUND, true);
        int nominal = ShieldPowerMath.nominalCapacity(tuning, bound);
        assertEquals(1 << 30, nominal);
        assertEquals(nominal, ShieldPowerMath.nominalCapacity(tuning, 4096),
                "1,024 capital emitters are 4,096 standard");
        assertEquals(1 << 30,
                ShieldPowerMath.allowedOvercharge(tuning, nominal, ShieldTuning.MAX_OVERCHARGE_PERMILLE_BOUND));
    }
}
