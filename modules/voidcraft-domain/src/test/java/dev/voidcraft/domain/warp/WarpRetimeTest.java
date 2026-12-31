package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A ship of a group is timed to come out on her beat after the leader, her progress never running backwards. */
class WarpRetimeTest {

    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());

    private static WarpRecord transit(long start, long ticks, int startPermille) {
        WarpRecord.Builder b = WarpRecord.idle(new ShipKey(7)).edit();
        b.state = Warp.State.TRANSIT;
        b.leg = Optional.of(new WarpLeg(new CelestialKey("voidcraft", "lane/sol-centauri"),
                new CelestialKey("voidcraft", "sol"), new CelestialKey("voidcraft", "centauri"), 42L, 4.13e16,
                startPermille, "Sol", "Alpha Centauri"));
        b.transitStart = start;
        b.transitTicks = ticks;
        return b.build();
    }

    @Test
    void sheComesOutOnTheTickSheIsTimedFor() {
        WarpRecord record = transit(0, 1_000, 0);
        WarpRecord retimed = machine.retime(record, 1_036, 400).record();
        assertEquals(1_036, retimed.transitStartTick() + retimed.transitTicks());
        assertEquals(WarpMachine.reachedAt(record, 400), WarpMachine.reachedAt(retimed, 400), "where she is, kept");
        for (long t = 400; t < 1_036; t++) {
            assertTrue(WarpMachine.reachedAt(retimed, t + 1) >= WarpMachine.reachedAt(retimed, t), "never back");
            assertTrue(WarpMachine.reachedAt(retimed, t) < 1000, "not out before " + t);
        }
        assertEquals(1000, WarpMachine.reachedAt(retimed, 1_036));
    }

    @Test
    void alreadyTimedSoOrNotInTransitOrPastTheTickSheIsLeftAlone() {
        WarpRecord record = transit(0, 1_000, 0);
        assertSame(record, machine.retime(record, 1_000, 400).record());
        assertSame(record, machine.retime(record, 300, 400).record(), "a tick already gone");
        WarpRecord idle = WarpRecord.idle(new ShipKey(7));
        assertSame(idle, machine.retime(idle, 1_000, 400).record());
    }

    /** ADR-0187 D20: a chaser put level with her, a whole permille on, and timed to come out with her. */
    @Test
    void aChaserIsPutBesideHerAndTimedToComeOutWithHer() {
        WarpRecord record = transit(0, 200, 0);
        WarpRecord kept = machine.keep(record, 410, 900, 80).record();
        assertEquals(400, WarpMachine.reachedAt(record, 80));
        assertEquals(410, WarpMachine.reachedAt(kept, 80), "put level, a little on");
        assertEquals(900, kept.transitStartTick() + kept.transitTicks());
        assertEquals(1000, WarpMachine.reachedAt(kept, 900));
        assertTrue(WarpMachine.reachedAt(kept, 899) < 1000);
        WarpRecord behind = machine.keep(record, 300, 900, 80).record();
        assertEquals(400, WarpMachine.reachedAt(behind, 80), "never back");
        assertSame(kept, machine.keep(kept, 410, 900, 80).record(), "already so");
        WarpRecord idle = WarpRecord.idle(new ShipKey(7));
        assertSame(idle, machine.keep(idle, 410, 900, 80).record());
        assertSame(record, machine.keep(record, 410, 80, 80).record(), "a tick already gone");
    }
}
