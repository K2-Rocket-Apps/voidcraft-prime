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

    // ------------------------------------------------------------------
    // Issue #149: the dimension-change leg of "no residue".
    // ------------------------------------------------------------------

    @Test
    @DisplayName("a level this client has not seen before drops what the last one left behind")
    void aNewLevelDropsTheLastLevelsTracers() {
        Object leftBehind = new Object();
        Object arrivedIn = new Object();
        WeaponFireClientState.observeLevel(leftBehind);
        WeaponFireClientState.effects().accept(
                1L, ORIGIN, ENDPOINT, true, WeaponKind.BEAM.ordinal(),
                WeaponFireClientState.tick());
        assertTrue(WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()) > 0);

        WeaponFireClientState.observeLevel(arrivedIn);

        assertEquals(
                0, WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()),
                "a tracer anchored to a ship id in the level just left must not survive the change");
    }

    @Test
    @DisplayName("the level it is already in, observed again, leaves live tracers alone")
    void theSameLevelKeepsItsTracers() {
        Object level = new Object();
        WeaponFireClientState.observeLevel(level);
        WeaponFireClientState.effects().accept(
                1L, ORIGIN, ENDPOINT, true, WeaponKind.BEAM.ordinal(),
                WeaponFireClientState.tick());

        WeaponFireClientState.observeLevel(level);
        WeaponFireClientState.observeLevel(level);

        assertTrue(
                WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()) > 0,
                "this is read every client tick: a same-level observation must not be a reset");
    }

    @Test
    @DisplayName("leaving a level for no level at all clears the store too")
    void leavingALevelForNoneClearsTheStore() {
        // The level is held in a local on purpose. Passing `new Object()` straight in leaves the
        // store's weak reference as the only one, and a collection before the next line would make
        // this test pass or fail on the garbage collector's timing rather than on the code.
        Object level = new Object();
        WeaponFireClientState.observeLevel(level);
        WeaponFireClientState.effects().accept(
                1L, ORIGIN, ENDPOINT, true, WeaponKind.BEAM.ordinal(),
                WeaponFireClientState.tick());

        WeaponFireClientState.observeLevel(null);

        assertEquals(
                0, WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()),
                "a client dropped back to the title screen holds nothing to draw on");
    }

    @Test
    @DisplayName("leaving a level still clears when that level has already been collected")
    void leavingACollectedLevelStillClearsTheStore() {
        // The production case this pins: the level is gone, the weak reference has cleared, and
        // `observedLevel.get()` now answers null for the same reason `level` is null. Comparing
        // those two alone would take the "nothing changed" branch and skip the reset.
        WeaponFireClientState.observeLevel(new Object());
        forceCollection();
        WeaponFireClientState.effects().accept(
                1L, ORIGIN, ENDPOINT, true, WeaponKind.BEAM.ordinal(),
                WeaponFireClientState.tick());

        WeaponFireClientState.observeLevel(null);

        assertEquals(
                0, WeaponFireClientState.effects().activeCount(WeaponFireClientState.tick()),
                "a reset that depends on whether the collector has run yet is not a reset");
    }

    /**
     * Makes a best effort to clear weak references to unreachable objects.
     *
     * <p>{@code System.gc()} is a hint, so this allocates until a reference it planted has cleared
     * rather than assuming one call was enough. It gives up rather than looping forever: the test
     * above is still correct on a collector that refuses, it just stops pinning as much.
     */
    private static void forceCollection() {
        java.lang.ref.WeakReference<Object> canary = new java.lang.ref.WeakReference<>(new Object());
        for (int attempt = 0; attempt < 50 && canary.get() != null; attempt++) {
            System.gc();
            byte[] pressure = new byte[1 << 20];
            assertEquals(1 << 20, pressure.length);
        }
    }

    @Test
    @DisplayName("a level change returns the spark allowance, not just the tracers")
    void aLevelChangeReturnsTheSparkAllowance() {
        long tick = WeaponFireClientState.tick();
        WeaponFireClientState.observeLevel(null);
        WeaponFireClientState.observeLevel(new Object());
        int first = WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick);
        assertTrue(first > 0, "fixture must start from a budget with something in it");
        for (int burst = 0; burst < 100; burst++) {
            WeaponFireClientState.sparkBudget().grantForImpact(true, 1_000, tick);
        }
        assertEquals(
                0, WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick),
                "fixture must have spent the tick out before the change under test");

        WeaponFireClientState.observeLevel(new Object());

        assertEquals(
                first, WeaponFireClientState.sparkBudget().grantForImpact(true, 4, tick),
                "a spent allowance must not follow the client into the next dimension");
    }

    @Test
    @DisplayName("the clock advances monotonically")
    void theClockAdvances() {
        long before = WeaponFireClientState.tick();

        WeaponFireClientState.advanceTick();

        assertEquals(before + 1, WeaponFireClientState.tick());
    }
}
