package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 (the master plan's B3): the wake a ship leaves where she went to warp and where she came out. Only a
 * supercapital or strategic warp scanner reads one, for 15 or 30 minutes; a Riptide wake fades in a quarter of that.
 * The book is bounded and kept in memory only.
 */
class WarpWakesTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, VAEL, 77L, 4.0e16, 0, "Sol", "Vael");
    private static final WorldPoint HERE = new WorldPoint(0, 128, 0);
    private static final long MINUTE = 20L * 60;

    private static WarpWakes.Wake wake(long ship, WarpWakes.End end, WorldPoint at, long tick, Warp.Kind kind) {
        return new WarpWakes.Wake(new ShipKey(ship), end, at, LEG, tick, kind, 5);
    }

    @Test
    void wakeExpiresAtFifteenAndThirtyMinutes() {
        WarpWakes book = new WarpWakes();
        book.left(wake(2, WarpWakes.End.DEPARTED, new WorldPoint(1_000, 128, 0), 0, Warp.Kind.NORMAL));
        assertEquals(1, book.readable(HERE, ComponentGrade.SUPERCAPITAL, 15 * MINUTE - 1).size());
        assertEquals(0, book.readable(HERE, ComponentGrade.SUPERCAPITAL, 15 * MINUTE).size(),
                "a supercapital scanner reads a wake for 15 minutes");
        assertEquals(1, book.readable(HERE, ComponentGrade.STRATEGIC, 30 * MINUTE - 1).size());
        assertEquals(0, book.readable(HERE, ComponentGrade.STRATEGIC, 30 * MINUTE).size(),
                "a strategic one for 30");
    }

    @Test
    void riptideWakeLastsAQuarter() {
        WarpWakes book = new WarpWakes();
        book.left(wake(2, WarpWakes.End.DEPARTED, new WorldPoint(1_000, 128, 0), 0, Warp.Kind.RIPTIDE));
        long quarter = 30 * MINUTE / 4;
        assertEquals(1, book.readable(HERE, ComponentGrade.STRATEGIC, quarter - 1).size());
        assertEquals(0, book.readable(HERE, ComponentGrade.STRATEGIC, quarter).size(),
                "a Riptide wake fades in a quarter of the time");
        book.left(wake(3, WarpWakes.End.DEPARTED, new WorldPoint(35_000, 128, 0), 0, Warp.Kind.RIPTIDE));
        assertEquals(List.of(), book.readable(HERE, ComponentGrade.STRATEGIC, 0).stream()
                .filter(w -> w.ship().equals(new ShipKey(3))).toList(),
                "and is read from half as far: 35 km is past a strategic scanner's 30 km on Riptide");
    }

    @Test
    void bookIsBounded() {
        WarpWakes book = new WarpWakes();
        for (int i = 0; i < 40; i++) {
            book.left(wake(100 + i, WarpWakes.End.DEPARTED, new WorldPoint(i, 128, 0), i, Warp.Kind.NORMAL));
        }
        assertEquals(WarpWakes.MAX_PER_SYSTEM, book.size(), "at most 32 wakes in one system");
        List<WarpWakes.Wake> read = book.readable(HERE, ComponentGrade.STRATEGIC, 40);
        assertTrue(read.stream().noneMatch(w -> w.ship().value() < 108), "the oldest go first");
        WarpWakes all = new WarpWakes();
        for (int i = 0; i < 400; i++) {
            CelestialKey system = new CelestialKey("voidcraft", "system/s" + i);
            WarpLeg leg = new WarpLeg(LANE, system, VAEL, 1L, 1.0e16, 0, "S" + i, "Vael");
            all.left(new WarpWakes.Wake(new ShipKey(1_000 + i), WarpWakes.End.DEPARTED, HERE, leg, i,
                    Warp.Kind.NORMAL, 3));
        }
        assertEquals(WarpWakes.MAX_WAKES, all.size(), "at most 256 on the server");
    }

    @Test
    void arrivedFromNeedsSupercapital() {
        WarpWakes book = new WarpWakes();
        book.left(wake(2, WarpWakes.End.ARRIVED, new WorldPoint(1_000, 128, 0), 0, Warp.Kind.TRANSWARP));
        for (ComponentGrade below : List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD, ComponentGrade.CAPITAL)) {
            assertEquals(List.of(), book.readable(HERE, below, 1), below + " reads no wake");
        }
        WarpWakes.Wake read = book.readable(HERE, ComponentGrade.SUPERCAPITAL, 1).get(0);
        assertEquals(WarpWakes.End.ARRIVED, read.end());
        assertEquals("Sol", read.leg().fromName(), "she arrived from Sol");
        assertEquals(VAEL, read.system(), "an arrival's wake lies in the system she came to");
    }

    @Test
    void oldWakesAreForgotten() {
        WarpWakes book = new WarpWakes();
        book.left(wake(2, WarpWakes.End.DEPARTED, HERE, 0, Warp.Kind.NORMAL));
        book.forget(30 * MINUTE);
        assertEquals(0, book.size(), "no class reads a wake older than 30 minutes, so none is kept");
    }
}
