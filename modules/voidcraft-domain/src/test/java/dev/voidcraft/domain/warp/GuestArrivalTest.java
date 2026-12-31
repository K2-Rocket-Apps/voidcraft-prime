package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine.Step;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * ADR-0187 D5 and D20, the owner's chase of 2026-12-30: when her host arrives, every guest of his bubble, and every
 * mate of a formation, comes out one beat after him as an ARRIVAL of her own: the same state, drop cause, effects
 * (from which the runtime makes the arrival's sound and words) and cooldown as a ship that flew the lane alone. Nothing
 * drops her: the one rule {@code endRides} and recovery use, {@link WarpRecovery#guest}, says ARRIVE once he is out,
 * and {@link SlipstreamJoin#ending} acts only on a drop-out.
 */
class GuestArrivalTest {

    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/sol-centauri"),
            new CelestialKey("voidcraft", "sol"), new CelestialKey("voidcraft", "centauri"), 42L, 4.13e16, 0, "Sol",
            "Alpha Centauri");
    private static final ShipKey HOST = new ShipKey(9);
    private static final long HIS_REQUEST = 7;
    private static final long HIS_END = 1_000;
    private static final long JOIN = 640;

    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());
    private final WarpFacts good = new WarpMachineTest.Builder().build();

    private static WarpRecord transit(ShipKey ship, long request, Kind kind, long start, long ticks) {
        WarpRecord.Builder b = WarpRecord.idle(ship).edit();
        b.state = State.TRANSIT;
        b.request = request;
        b.kind = kind;
        b.leg = Optional.of(LEG);
        b.transitStart = start;
        b.transitTicks = ticks;
        return b.build();
    }

    /** {@code WarpGroups.dropBeatTicks}'s beat a place, by drive (bootstrap owns it; its value here only spaces). */
    private static long beat(Kind kind) {
        return switch (kind) {
            case TRANSWARP -> 3;
            case RIPTIDE -> 8;
            default -> 12;
        };
    }

    /** What one ship's drive does from {@code from} until it is placed: each step's effects, in order. */
    private record Out(long arrivedOn, Step arriving, Step placed) { }

    private Out fly(WarpRecord record, long from) {
        WarpRecord r = record;
        for (long t = from; t < from + 5_000; t++) {
            Step step = machine.tick(r, good, t);
            r = step.record();
            if (r.state() != State.TRANSIT) {
                return new Out(t, step, machine.placed(r, r.request(), t + 1));
            }
        }
        throw new AssertionError("never came out: " + r);
    }

    private static void anArrival(Out out, long request, String who) {
        assertEquals(State.ARRIVING, out.arriving().record().state(), who);
        assertEquals(DropCause.NONE, out.arriving().record().dropCause(), who);
        assertEquals(1000, out.arriving().record().reachedPermille(), who);
        assertEquals(List.of(new WarpEffect.MoveToLanePoint(request, 1000, true, DropCause.NONE)),
                out.arriving().effects(), who + ": moved to the lane's end as an arrival, no drop-out alert");
        assertEquals(State.COOLDOWN, out.placed().record().state(), who);
        assertEquals(Optional.empty(), out.placed().record().interrupted(), who + ": nothing left to resume");
        assertEquals(List.of(new WarpEffect.Alert("Dropping out of warp. Welcome to Alpha Centauri.")),
                out.placed().effects(), who + ": an arrival's words");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void everyGuestAndFormationMateComesOutABeatAfterHimAsAnArrival(Kind kind) {
        WarpRecord his = transit(HOST, HIS_REQUEST, kind, 0, HIS_END);
        Out him = fly(his, JOIN);
        assertEquals(HIS_END, him.arrivedOn());
        anArrival(him, HIS_REQUEST, "he");
        WarpRecord hisOut = him.placed().record();

        List<WarpRecord> riders = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        for (int place = 1; place <= 3; place++) {
            ShipKey guest = new ShipKey(20 + place);
            WarpRecord.Bubble bubble = new WarpRecord.Bubble(HOST, HIS_REQUEST, BubbleSlots.Side.BEHIND, 0, 0, 0,
                    455 + 60 * place);
            long end = HIS_END + place * beat(kind);
            riders.add(SlipstreamJoin.boarded(transit(guest, 30 + place, kind, 0, 1_400), bubble,
                    WarpMachine.reachedAt(his, JOIN), end, JOIN));
            ends.add(end);
        }
        for (int place = 1; place <= 2; place++) {
            // A formation mate is no guest: she flies her own warp, timed by the group to his end plus her beat.
            long end = HIS_END + place * beat(kind);
            riders.add(machine.retime(transit(new ShipKey(40 + place), 50 + place, kind, 0, 900), end, JOIN)
                    .record());
            ends.add(end);
        }
        for (int i = 0; i < riders.size(); i++) {
            WarpRecord rider = riders.get(i);
            String who = (rider.bubble().isPresent() ? "guest " : "formation mate ") + rider.ship() + " " + kind;
            if (rider.bubble().isPresent()) {
                long between = HIS_END + 1;
                WarpRecord stillIn = rider;
                for (long t = JOIN; t <= between; t++) {
                    stillIn = machine.tick(stillIn, good, t).record();
                }
                assertEquals(State.TRANSIT, stillIn.state(), who + ": still in on the tick after his");
                assertEquals(WarpRecovery.Fate.ARRIVE, WarpRecovery.guest(rider.bubble().get(), Optional.of(hisOut),
                        WarpMachine.reachedAt(stillIn, between)).fate(), who);
                assertEquals(Optional.empty(), SlipstreamJoin.ending(machine, stillIn, Optional.of(hisOut), between),
                        who + ": the ride's ending leaves her to come out by herself");
            }
            Out out = fly(rider, JOIN);
            assertEquals(ends.get(i), out.arrivedOn(), who + ": on her beat after him");
            assertTrue(out.arrivedOn() > him.arrivedOn(), who);
            anArrival(out, rider.request(), who);
        }
    }
}
