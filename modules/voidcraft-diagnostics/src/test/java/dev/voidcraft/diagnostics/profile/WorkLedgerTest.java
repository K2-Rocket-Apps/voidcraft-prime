package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WorkLedgerTest {
    private final AtomicLong time = new AtomicLong();
    private final WorkLedger ledger = new WorkLedger(time::get);
    private final ShipHandle first = new ShipHandle(new ShipKey(52), ShipEpoch.INITIAL);
    private final ShipHandle second = new ShipHandle(new ShipKey(54), ShipEpoch.INITIAL);
    private final List<ShipHandle> asked = new ArrayList<>();
    private final ShipLabels labels = ship -> {
        asked.add(ship);
        return ship.equals(first) ? "voidcraft-spawn-1-endeavour" : "voidcraft-spawn-2-strake";
    };

    private java.util.Map<ShipHandle, Integer> aliases() {
        var found = new java.util.HashMap<ShipHandle, Integer>();
        for (var ship : overview().ships()) {
            found.put(ship.name().startsWith("Endeavour") ? first : second, ship.id());
        }
        return found;
    }

    private TickOverview overview() {
        return ledger.overview(FocusKind.NONE, 0, labels);
    }

    /** STATIONS 2, outside 6, SHIELDS on the first ship 2, DAMAGE shared 1 then nested on the second 4, DAMAGE 1. */
    private void nestedTick() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        time.addAndGet(2000);
        ledger.outside();
        time.addAndGet(6000);
        ledger.next(6, TickWork.SHIELDS, first);
        time.addAndGet(2000);
        ledger.next(7, TickWork.DAMAGE);
        time.addAndGet(1000);
        ledger.enter(second);
        time.addAndGet(4000);
        ledger.leave();
        time.addAndGet(1000);
        ledger.finish(17_000, 14_000, 0);
    }

    @Test
    void reconcilesNestedDamageAndUnattributedCostsWithoutChargingTwice() {
        nestedTick();
        var o = overview();
        assertEquals(1, o.ticks());
        assertEquals(1, o.solves());
        assertEquals(17, o.wallUs());
        assertEquals(14, o.cpuUs());
        assertEquals(6, o.minecraftUs(), "Minecraft is what was outside Voidcraft's callbacks");
        assertEquals(10, o.voidcraftUs());
        assertEquals(1, o.otherUs());
        assertEquals(6, o.shipsUs());
        assertEquals(4, o.sharedUs());
        assertEquals(2, o.ships().size());
        var top = o.ships().get(0);
        assertEquals(4, top.meanUs());
        assertEquals("Strake", top.name());
        assertNotEquals(54, top.id(), "an alias, never the ship key");
        assertEquals(List.of(new TickOverview.Share(TickWork.DAMAGE.ordinal(), 4)), top.top());
        assertEquals("Endeavour", o.ships().get(1).name());
        assertEquals(TickWork.DAMAGE.ordinal(), o.systems().get(0).id());
        assertEquals(6, o.systems().get(0).meanUs());
        assertEquals(3, o.systems().size(), "only systems that ran");
        assertEquals(7, o.phases().get(0).id());
        assertEquals(6, o.phases().get(0).meanUs());
        assertEquals(List.of(new TickOverview.Tick(17, 6, 0, 10)), o.recent());
        assertEquals(0, o.skiesUs(), "no engine hook was marked: nothing is the engine's");
        assertEquals(2, asked.size(), "each listed ship is named once");

        var ship = ledger.overview(FocusKind.SHIP, top.id(), labels).focus().orElseThrow();
        assertEquals(4, ship.meanUs());
        assertEquals("Strake", ship.name());
        assertEquals(TickWork.DAMAGE.ordinal(), ship.systems().get(0).id());
        assertEquals(4, ship.systems().get(0).peakUs());

        var damage = ledger.overview(FocusKind.SYSTEM, TickWork.DAMAGE.ordinal(), labels).focus().orElseThrow();
        assertEquals(6, damage.meanUs());
        assertEquals(2, damage.sharedUs(), "its time that belongs to no ship");
        assertEquals(1, damage.ships().size());
        assertEquals(4, damage.ships().get(0).meanUs());
        assertTrue(damage.ships().get(0).top().isEmpty());
        assertTrue(ledger.overview(FocusKind.SHIP, 999, labels).focus().isEmpty(), "a ship not here is not found");
        var idle = ledger.overview(FocusKind.SYSTEM, TickWork.WARP.ordinal(), labels).focus().orElseThrow();
        assertEquals(0, idle.meanUs());
        assertTrue(idle.ships().isEmpty());
    }

    /**
     * A whole tick as the engine's marks give it: the engine before the start-of-tick callback, inside vanilla's tick
     * with Voidcraft's work nested in it, and after the end-of-tick callback, again with Voidcraft's work nested.
     */
    private void engineTick() {
        ledger.begin(true);
        ledger.outside();
        ledger.engineEnter(); // the engine's preTick, before Voidcraft's start-of-tick callback
        time.addAndGet(3000);
        ledger.engineLeave();
        time.addAndGet(1000); // vanilla, before the callback
        ledger.unassigned(); // the start-of-tick callback
        ledger.next(0, TickWork.SCHEDULER);
        time.addAndGet(2000);
        ledger.outside();
        time.addAndGet(2000); // vanilla
        ledger.engineEnter(); // the engine's chunk loading, inside vanilla's tick
        time.addAndGet(1000);
        ledger.enter(null, TickWork.SHIP_ENGINE); // Voidcraft's mixin inside it
        time.addAndGet(1000);
        ledger.leave();
        time.addAndGet(1000);
        ledger.engineLeave();
        time.addAndGet(3000); // vanilla
        ledger.unassigned(); // the end-of-tick callback
        time.addAndGet(1000);
        ledger.next(3, TickWork.HELM);
        time.addAndGet(2000);
        ledger.unassigned();
        ledger.outside();
        time.addAndGet(1000);
        ledger.engineEnter(); // the engine's postTick, after Voidcraft's end-of-tick callback
        time.addAndGet(2000);
        ledger.enter(null, TickWork.SHIP_ENGINE); // a listener of Voidcraft's the engine calls
        time.addAndGet(1000);
        ledger.leave();
        time.addAndGet(2000);
        ledger.engineLeave();
        ledger.finish(23_000, -1, 0);
    }

    @Test
    void theEnginesWorkBeforeInsideAndAfterVoidcraftsCallbacksIsItsOwnAndTheSplitAddsUp() {
        engineTick();
        var o = overview();
        assertEquals(23, o.wallUs());
        assertEquals(7, o.minecraftUs(), "vanilla only: 1 before the callback, 5 in its tick, 1 after the callback");
        assertEquals(9, o.skiesUs(), "3 before, 2 inside, 4 after: not Voidcraft's work nested in it");
        assertEquals(6, o.voidcraftUs(), "SCHEDULER 2, HELM 2, and the 2 of Voidcraft's the engine called");
        assertEquals(1, o.otherUs());
        assertEquals(o.wallUs(), o.minecraftUs() + o.skiesUs() + o.voidcraftUs() + o.otherUs());
        var inside = o.systems().stream().filter(w -> w.id() == TickWork.SHIP_ENGINE.ordinal()).findFirst()
                .orElseThrow();
        assertEquals(2, inside.meanUs(), "counted once, as Voidcraft's");
        assertEquals(2, inside.calls());
        assertEquals(List.of(new TickOverview.Tick(23, 7, 9, 6)), o.recent());
    }

    @Test
    void enginesCallsNestCountOnceAndGiveBackWhatTheTickWasDoing() {
        ledger.begin(true);
        ledger.next(3, TickWork.HELM);
        time.addAndGet(1000);
        ledger.engineEnter();
        time.addAndGet(1000);
        ledger.engineEnter();
        time.addAndGet(2000);
        ledger.engineLeave();
        time.addAndGet(1000);
        ledger.engineLeave();
        time.addAndGet(1000); // HELM again
        ledger.engineLeave(); // one too many: ignored
        time.addAndGet(1000);
        ledger.finish(7000, -1, 0);
        var o = overview();
        assertEquals(4, o.skiesUs());
        assertEquals(3, o.voidcraftUs());
        assertEquals(3, o.systems().get(0).meanUs(), "HELM, either side of the engine");
        assertEquals(3, o.phases().get(0).meanUs(), "and its phase");
    }

    @Test
    void anEngineCallLeftOpenDropsTheTickAndAnUnopenedTickCountsNoEngine() {
        ledger.begin(true);
        ledger.engineEnter();
        time.addAndGet(5000);
        ledger.finish(5000, -1, 0);
        assertEquals(0, ledger.ticks(), "the engine's call never ended: the interval is inconsistent");
        // The fallback: the tick is measured from Voidcraft's start-of-tick callback, so an engine call before it is
        // neither counted nor in the wall.
        ledger.engineEnter();
        time.addAndGet(4000);
        ledger.engineLeave();
        ledger.begin(true);
        ledger.next(0, TickWork.SCHEDULER);
        time.addAndGet(1000);
        ledger.finish(1000, -1, 0);
        var o = overview();
        assertEquals(0, o.skiesUs());
        assertEquals(1, o.wallUs());
    }

    @Test
    void twoShipsWithOneNameAreToldApartByTheirAlias() {
        ledger.begin(true);
        ledger.next(6, TickWork.PROPULSION, first);
        time.addAndGet(3000);
        ledger.next(6, TickWork.PROPULSION, second);
        time.addAndGet(1000);
        ledger.finish(4000, -1, 0);
        var o = ledger.overview(FocusKind.NONE, 0, ship -> "voidcraft-spawn-" + ship.ship().value() + "-strake");
        var a = o.ships().get(0);
        var b = o.ships().get(1);
        assertEquals("Strake " + a.id(), a.name());
        assertEquals("Strake " + b.id(), b.name());
        assertEquals(-1, o.cpuUs());
    }

    @Test
    void recentHoldsEveryTickOfTheIntervalOldestFirstAndTheNewestSixtyFour() {
        for (int i = 1; i <= 70; i++) {
            ledger.begin(true);
            ledger.next(0, TickWork.SCHEDULER);
            time.addAndGet(i * 1_000_000L);
            ledger.outside();
            time.addAndGet(2_000_000);
            ledger.finish(i * 1_000_000L + 2_500_000, -1, 0);
        }
        var o = overview();
        assertEquals(70, o.ticks());
        assertEquals(64, o.recent().size());
        assertEquals(new TickOverview.Tick(9500, 2000, 0, 7000), o.recent().get(0));
        assertEquals(new TickOverview.Tick(72500, 2000, 0, 70000), o.recent().get(63));
        ledger.roll();
        ledger.begin(true);
        ledger.finish(1_000_000, -1, 0);
        assertEquals(List.of(new TickOverview.Tick(1000, 0, 0, 0)), overview().recent());
    }

    @Test
    void boundedOverflowAndResetPreventHistoricalOrReincarnatedLookups() {
        ledger.begin(true);
        for (int i = 1; i <= 257; i++) {
            ledger.next(6, TickWork.PROPULSION, new ShipHandle(new ShipKey(i), ShipEpoch.INITIAL));
            time.addAndGet(1000);
        }
        ledger.finish(257_000, -1, 0);
        var o = ledger.overview(FocusKind.NONE, 0, ShipLabels.NONE);
        assertEquals(TickOverview.SHIPS, o.ships().size());
        assertEquals(256 - TickOverview.SHIPS, o.moreShips());
        assertEquals(257 - TickOverview.SHIPS, o.moreShipsUs(), "the rest and the overflow beyond 256 ships");
        assertEquals(257, o.shipsUs());
        assertEquals("", o.ships().get(0).name());
        int alias = o.ships().get(0).id();
        ledger.roll();
        ledger.begin(true);
        ledger.next(6, TickWork.PROPULSION, new ShipHandle(new ShipKey(1), new ShipEpoch(2)));
        time.addAndGet(1000);
        ledger.finish(1000, -1, 0);
        assertTrue(ledger.overview(FocusKind.SHIP, alias, ShipLabels.NONE).focus().isEmpty());
        assertEquals(1, overview().ships().size());
        ledger.reset();
        assertEquals(0, overview().ships().size());
    }

    @Test
    void anAliasFollowsTheSameIncarnationAcrossConsecutiveIntervals() {
        nestedTick();
        int alias = overview().ships().get(0).id();
        ledger.roll();
        nestedTick();
        assertEquals(alias, overview().ships().get(0).id());
    }

    @Test
    void aDroppedIntervalLosesItsSamplesButNotTheShipsAliases() {
        nestedTick();
        var before = aliases();
        ledger.roll();
        // A callback that threw left a call open: the interval cannot be trusted, but the ships are the same ships,
        // the one seen in it and the one seen only in the interval before.
        ledger.begin(true);
        ledger.enter(first);
        time.addAndGet(1000);
        ledger.finish(1000, -1, 0);
        assertEquals(0, ledger.ticks());
        assertEquals(0, overview().ships().size(), "the dropped interval's samples are gone");
        nestedTick();
        assertEquals(1, ledger.ticks());
        assertEquals(before, aliases(), "and both ships are listed under their aliases");
        // A tick begun again before the last one finished drops its time too, and keeps the aliases.
        ledger.roll();
        ledger.begin(true);
        ledger.next(6, TickWork.SHIELDS, first);
        time.addAndGet(5000);
        nestedTick();
        assertEquals(1, ledger.ticks());
        assertEquals(17, overview().wallUs(), "the unfinished tick's 5 us are not in the interval");
        assertEquals(2, overview().ships().stream().filter(s -> s.id() == before.get(first)).findFirst()
                .orElseThrow().meanUs());
        assertEquals(before, aliases());
        // A reset (a new world, or nobody watching in detail) is what forgets them.
        ledger.reset();
        nestedTick();
        assertNotEquals(before, aliases());
    }

    @Test
    void aFailingNameSourceCostsOnlyTheNames() {
        nestedTick();
        var o = ledger.overview(FocusKind.NONE, 0, ship -> {
            throw new IllegalStateException("engine gone");
        });
        assertEquals("", o.ships().get(0).name());
    }

    @Test
    void offDoesNotReadClockAndSkippedSystemContributesZeroToMean() {
        var off = new WorkLedger(() -> { throw new AssertionError("timed disabled detail"); });
        off.begin(false);
        assertFalse(off.enabled());
        off.next(7, TickWork.DAMAGE);
        off.enter(first);
        off.leave();
        off.outside();
        off.engineEnter();
        off.enter(null, TickWork.SHIP_ENGINE);
        off.leave();
        off.engineLeave();
        off.finish(123, -1, 0);
        ledger.begin(true);
        ledger.next(7, TickWork.DAMAGE, first);
        time.addAndGet(8000);
        ledger.finish(8000, -1, 0);
        ledger.begin(true);
        ledger.finish(1000, -1, 0);
        var row = overview().systems().get(0);
        assertEquals(4, row.meanUs());
        assertEquals(8, row.peakUs());
        assertEquals(1, row.active());
        assertEquals(1, row.calls());
        ledger.skippedSolve();
        assertEquals(2, overview().solves(), "skipped outside an enabled tick is not counted");
    }

    @Test
    void rejectsAnImpossibleMeasurementInsteadOfInventingAResidual() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        time.addAndGet(10_000);
        ledger.finish(6_000, 0, 0);
        assertEquals(0, ledger.ticks());
    }

    @Test
    void nestingBeyondTheSupportedDepthIsUnassigned() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        for (int n = 0; n < 9; n++) {
            ledger.enter(first);
        }
        time.addAndGet(10_000);
        for (int n = 0; n < 9; n++) {
            ledger.leave();
        }
        time.addAndGet(3_000);
        ledger.finish(13_000, 0, 0);
        var o = overview();
        assertEquals(10, o.otherUs());
        assertEquals(3, o.sharedUs());
    }

    @Test
    void priorSlackCannotCoverOverbillingAnotherTick() {
        ledger.begin(true);
        ledger.finish(10_000, 0, 0);
        ledger.begin(true);
        ledger.next(7, TickWork.SENSORS);
        time.addAndGet(10_000);
        ledger.finish(6_000, 0, 0);
        assertEquals(0, ledger.ticks());
    }

    @Test
    void roundingNeverMakesAListExceedItsTotal() {
        var ships = new ArrayList<ShipHandle>();
        for (int i = 1; i <= 40; i++) {
            ships.add(new ShipHandle(new ShipKey(i), ShipEpoch.INITIAL));
        }
        for (int tick = 0; tick < 7; tick++) {
            ledger.begin(true);
            int w = 0;
            for (var ship : ships) {
                ledger.next(3, TickWork.values()[w++ % TickWork.values().length], ship);
                time.addAndGet(999 + w);
            }
            ledger.next(4, TickWork.SPACE);
            time.addAndGet(1333);
            ledger.outside();
            time.addAndGet(777);
            ledger.finish(200_000, -1, 3);
        }
        // The constructor checks every sum; getting here proves they hold. Each part, rounded down: Voidcraft's
        // 40 ships of 999 + w ns and SPACE's 1,333 ns are 42,113 ns; Minecraft's 777 ns; nothing of the engine.
        var o = ledger.overview(FocusKind.SYSTEM, TickWork.SPACE.ordinal(), ShipLabels.NONE);
        assertEquals(200, o.wallUs());
        assertEquals(42, o.voidcraftUs());
        assertEquals(0, o.minecraftUs());
        assertEquals(0, o.skiesUs());
        assertEquals(158, o.otherUs());
        assertEquals(8, o.moreShips());
        assertTrue(o.gcUs() > 0);
    }
}
