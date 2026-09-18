package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The session-lifetime reset, which is what Issue #149's "no residue after a disconnect" criterion
 * actually rests on.
 *
 * <p>This class names no Minecraft type, so the reset is testable here even though the events that
 * fire it are not. What remains untested is only the one-line wiring in
 * {@code WeaponFireClientNetworking.registerAll} and, beyond it, Minecraft's own behaviour on a
 * dimension change — neither reachable without a running client.
 */
class WeaponFireClientStateTest {

    private static final ModelPoint ORIGIN = new ModelPoint(0.0, 0.0, 0.0);
    private static final ModelPoint ENDPOINT = new ModelPoint(6.0, 0.0, 0.0);

    @Test
    @DisplayName("reset drops every live tracer")
    void resetDropsEveryTracer() {
        WeaponFireClientState.effects().accept(
                1L, ORIGIN, ENDPOINT, true, WeaponKind.SPINAL.ordinal(),
                WeaponFireClientState.tick());
        assertTrue(WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()) > 0);

        WeaponFireClientState.reset();

        assertEquals(
                0, WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()),
                "a reconnecting client must not keep a tracer anchored to a stale ship id");
    }

    @Test
    @DisplayName("reset also returns the spark allowance, not just the tracers")
    void resetAlsoReturnsTheSparkAllowance() {
        long tick = WeaponFireClientState.tick();
        WeaponFireClientState.reset();
        int first = WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick);
        assertTrue(first > 0, "fixture must start from a budget with something in it");
        for (int burst = 0; burst < 100; burst++) {
            WeaponFireClientState.sparkBudget().grantForImpact(true, 1_000, tick);
        }
        assertEquals(
                0, WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick),
                "fixture must have spent the tick out before the reset under test");

        WeaponFireClientState.reset();

        assertEquals(
                first, WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick),
                "a spent allowance must not follow the client into the next session");
    }

    @Test
    @DisplayName("reset leaves the tick clock alone, so a tracer can never outlive its own start")
    void resetLeavesTheClockAlone() {
        long before = WeaponFireClientState.tick();

        WeaponFireClientState.reset();

        assertEquals(before, WeaponFireClientState.tick());
    }

    @Test
    @DisplayName("the store and the budget are single live instances the whole client shares")
    void theStoreAndBudgetAreSingleInstances() {
        assertSame(WeaponFireClientState.effects(), WeaponFireClientState.effects());
        assertSame(WeaponFireClientState.sparkBudget(), WeaponFireClientState.sparkBudget());
    }

    @Test
    @DisplayName("the clock advances monotonically")
    void theClockAdvances() {
        long before = WeaponFireClientState.tick();

        WeaponFireClientState.advanceTick();

        assertEquals(before + 1, WeaponFireClientState.tick());
    }
}
