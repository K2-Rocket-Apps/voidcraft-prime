package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Turbulence is seen coming, lands in three blows, and is over in time, wherever on her lane it lies. */
class WarpTurbulenceTest {

    @Test
    void itIsSeenComingFortyEightTicksBeforeItsFirstBlow() {
        WarpTurbulence.Storm storm = new WarpTurbulence.Storm(1_000, 99, 300_000);
        assertEquals(1_048, storm.blowTick(0));
        assertEquals(1_048 + 35, storm.blowTick(1));
        assertEquals(1_048 + 78, storm.blowTick(2));
        assertEquals(1_048 + 158, storm.endTick());
        assertEquals(3, WarpTurbulence.blows());
        assertEquals(48, WarpTurbulence.WARNING_TICKS, "the client's 2.4 s warning");
    }

    @Test
    void itsHeatIsSplitOverTheThreeBlowsAndAddsUpToTheWhole() {
        for (int magnitude : new int[] {1, 2, 3, 100, 250_000, 999_999, 1_000_000}) {
            WarpTurbulence.Storm storm = new WarpTurbulence.Storm(0, 0, magnitude);
            int sum = 0;
            for (int i = 0; i < WarpTurbulence.blows(); i++) {
                assertTrue(storm.heat(i) >= 0);
                sum += storm.heat(i);
            }
            assertEquals(magnitude, sum, "magnitude " + magnitude);
        }
        assertEquals(83_333, new WarpTurbulence.Storm(0, 0, 250_000).heat(0));
        assertEquals(83_334, new WarpTurbulence.Storm(0, 0, 250_000).heat(2));
    }

    @Test
    void whereItFitsItLandsWhereItWasPlanned() {
        // A 60 s transit from tick 0: planned to strike at tick 600.
        assertEquals(OptionalLong.of(552), WarpTurbulence.warnTick(600, 0, 1_200));
    }

    @Test
    void neverWithinThreeSecondsOfTheSnap() {
        OptionalLong warn = WarpTurbulence.warnTick(20, 0, 1_200);
        assertEquals(OptionalLong.of(60), warn, "its warning comes 3 s after she snapped into the lane");
    }

    @Test
    void overTwoSecondsBeforeTheDropOut() {
        long drop = 1_200;
        WarpTurbulence.Storm storm = new WarpTurbulence.Storm(WarpTurbulence.warnTick(1_190, 0, drop).getAsLong(), 0,
                1);
        assertEquals(drop - 40, storm.endTick(), "nothing of it is left 2 s before she drops out");
    }

    @Test
    void onAVeryShortTripItIsLeftOut() {
        assertEquals(OptionalLong.empty(), WarpTurbulence.warnTick(150, 0, 305));
        assertTrue(WarpTurbulence.warnTick(150, 0, 306).isPresent(), "306 ticks is just long enough");
        assertEquals(OptionalLong.of(60), WarpTurbulence.warnTick(150, 0, 306));
    }

    @Test
    void theTickHerRunReachesAPlaceIsTheFirstTickThatSaysSo() {
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        WarpRecord.Builder b = WarpRecord.idle(new ShipKey(7)).edit();
        b.state = dev.voidcraft.model.warp.Warp.State.TRANSIT;
        b.leg = Optional.of(new WarpLeg(new CelestialKey("voidcraft", "lane/sol-centauri"), sol,
                new CelestialKey("voidcraft", "centauri"), 42L, 4.13e16, 300, "Sol", "Alpha Centauri"));
        b.transitStart = 1_000;
        b.transitTicks = 3_333;
        WarpRecord record = b.build();
        for (int permille : new int[] {301, 450, 777, 999}) {
            long tick = WarpTurbulence.tickAt(record, permille);
            assertTrue(WarpMachine.reachedAt(record, tick) >= permille, "at " + permille);
            assertTrue(WarpMachine.reachedAt(record, tick - 1) < permille, "not before " + permille);
        }
    }

    @Test
    void eachTurbulenceHasItsOwnSeedAndTheSameOneEveryTime() {
        assertEquals(WarpTurbulence.seed(7, "a"), WarpTurbulence.seed(7, "a"));
        assertNotEquals(WarpTurbulence.seed(7, "a"), WarpTurbulence.seed(8, "a"));
        assertNotEquals(WarpTurbulence.seed(7, "a"), WarpTurbulence.seed(7, "b"));
    }
}
