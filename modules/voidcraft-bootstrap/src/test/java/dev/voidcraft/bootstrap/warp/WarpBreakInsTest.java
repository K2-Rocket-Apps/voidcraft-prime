package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: what the warp keeps of each break-in for the far hulls (who is shown whom, and until when), and whom its
 * cues are told to, without a server.
 */
class WarpBreakInsTest {

    private static final ShipKey CHASER = new ShipKey(2);
    private static final ShipKey HOST = new ShipKey(1);
    private static final ShipKey WING = new ShipKey(3);
    private static final Map<ShipKey, Long> IDS = Map.of(CHASER, 20L, HOST, 10L, WING, 30L);

    private final Map<ShipKey, OptionalLong> requests = new HashMap<>(Map.of(CHASER, OptionalLong.of(7),
            HOST, OptionalLong.of(5), WING, OptionalLong.of(5)));

    private List<FarHullSight.BreakIn> open(WarpBreakIns ins, long now) {
        Function<ShipKey, OptionalLong> transit = ship -> requests.getOrDefault(ship, OptionalLong.empty());
        return ins.open(now, transit, ship -> OptionalLong.of(IDS.get(ship)), host -> List.of(WING));
    }

    @Test
    void aLockedTearIsKeptByEngineIdWithTheBubblesMates() {
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 100, 7, 5);
        assertEquals(List.of(new FarHullSight.BreakIn(20, 10, Set.of(30L), Warp.BreachStage.BREAKING_IN, -1, true)),
                open(ins, 120));
    }

    @Test
    void theTearStartsItsLastTwoHundredTicksAndAJoinKeepsThem() {
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 100, 7, 5);
        ins.told(CHASER, HOST, Warp.BreachStage.TEAR, 200, 7, 5);
        ins.told(CHASER, HOST, Warp.BreachStage.JOINED, 210, 7, 5);
        assertEquals(200, open(ins, 300).get(0).tornAt(), "red if the join restarted the window");
        assertEquals(1, open(ins, 400).size());
        assertTrue(open(ins, 401).isEmpty());
        assertTrue(ins.isEmpty(), "red if an ended break-in were kept for ever");
    }

    @Test
    void itIsLetGoWhenItFailsOrEitherLeavesThatWarp() {
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 100, 7, 5);
        ins.told(CHASER, HOST, Warp.BreachStage.FAILED, 110, 7, 5);
        assertTrue(ins.isEmpty());
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 120, 7, 5);
        requests.put(HOST, OptionalLong.empty()); // he dropped out
        assertTrue(open(ins, 130).isEmpty());
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 140, 7, 5);
        requests.put(HOST, OptionalLong.of(6)); // another warp of his
        assertTrue(open(ins, 150).isEmpty(), "red if a later warp of his were taken for that one");
    }

    @Test
    void aLookThatCannotNameOneOfItsShipsShowsNothingAndKeepsIt() {
        // CLOSING is told once. Let go on one look where the engine did not know a ship (while she is moved), it was
        // not told again before BREAKING_IN, and the corridor stayed empty for that whole time.
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.CLOSING, 50, 7, 5);
        Function<ShipKey, OptionalLong> transit = ship -> requests.getOrDefault(ship, OptionalLong.empty());
        assertTrue(ins.open(60, transit, ship -> ship.equals(HOST) ? OptionalLong.empty() : OptionalLong.of(IDS.get(
                ship)), host -> List.of(WING)).isEmpty(), "nothing shown of it while he cannot be named");
        assertEquals(1, open(ins, 62).size(), "red if that one look had let it go");
    }

    @Test
    void aChaserStillSpinningUpForThatWarpIsInIt() {
        assertEquals(OptionalLong.of(7), WarpRuntime.inWarpOf(Warp.State.ENGAGING, 7),
                "red if a chaser told CLOSING while her drive spins up were taken for one who left");
        assertEquals(OptionalLong.of(7), WarpRuntime.inWarpOf(Warp.State.TRANSIT, 7));
        assertTrue(WarpRuntime.inWarpOf(Warp.State.DROPPING_OUT, 7).isEmpty());
        assertTrue(WarpRuntime.inWarpOf(Warp.State.READY, 7).isEmpty());
    }

    @Test
    void closingIsKeptOnlyUntilTheTearIsLockedAndNeverOverALaterStage() {
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.CLOSING, 50, 7, 5);
        assertEquals(Warp.BreachStage.CLOSING, open(ins, 60).get(0).stage());
        ins.told(CHASER, HOST, Warp.BreachStage.BREAKING_IN, 100, 7, 5);
        ins.told(CHASER, HOST, Warp.BreachStage.CLOSING, 101, 7, 5);
        assertEquals(Warp.BreachStage.BREAKING_IN, open(ins, 110).get(0).stage());
    }

    @Test
    void eachCrewIsShownWhatItsOwnShipIsShown() {
        UUID pilot = new UUID(0, 1);
        UUID captain = new UUID(0, 2);
        UUID wingman = new UUID(0, 3);
        UUID stranger = new UUID(0, 4);
        Map<Long, List<UUID>> crews = Map.of(20L, List.of(pilot), 10L, List.of(captain), 30L, List.of(wingman),
                40L, List.of(stranger));
        Map<UUID, Set<Long>> shown = WarpRuntime.breachShown(List.of(new FarHullSight.BreakIn(20, 10, Set.of(30L),
                Warp.BreachStage.BREAKING_IN, -1, true)), id -> crews.getOrDefault(id, List.of()), 100);
        assertEquals(Map.of(pilot, Set.of(10L, 30L), captain, Set.of(20L), wingman, Set.of(20L)), shown);
        assertFalse(shown.containsKey(stranger));
    }

    @Test
    void theBubblesCrewsAreNotToldABreakInByAChaserHerStealthHidesFromThem() {
        // ADR-0148 D5 as the warp's events have it: what says where a hidden ship is is withheld from those she is
        // hidden from. Red if the cue gave away a camouflaged chaser whose far hull is withheld.
        assertTrue(WarpRuntime.breachToldTo(Warp.BreachRole.CHASER, true), "her own crew are aboard her");
        assertFalse(WarpRuntime.breachToldTo(Warp.BreachRole.HOST, true));
        assertFalse(WarpRuntime.breachToldTo(Warp.BreachRole.MATE, true));
        assertTrue(WarpRuntime.breachToldTo(Warp.BreachRole.HOST, false));
        assertTrue(WarpRuntime.breachToldTo(Warp.BreachRole.MATE, false));
    }

    @Test
    void whileSheClosesOnlyTheCrewsToldOfHerAreShownHerAndSheThem() {
        UUID pilot = new UUID(0, 1);
        UUID captain = new UUID(0, 2);
        UUID wingman = new UUID(0, 3);
        Map<Long, List<UUID>> crews = Map.of(20L, List.of(pilot), 10L, List.of(captain), 30L, List.of(wingman));
        // The host's scanner reads and told him; his wingman's does not.
        Map<UUID, Set<Long>> shown = WarpRuntime.breachShown(List.of(new FarHullSight.BreakIn(20, 10, Set.of(30L),
                Warp.BreachStage.CLOSING, -1, true)), id -> crews.getOrDefault(id, List.of()),
                (chaser, own) -> own == 10L, 100);
        assertEquals(Map.of(pilot, Set.of(10L), captain, Set.of(20L)), shown,
                "red if a crew never told saw her, or she them");
    }

    @Test
    void sheWhoGotAwayIsKeptWhileHerGoingIsPictured() {
        WarpBreakIns ins = new WarpBreakIns();
        ins.told(CHASER, HOST, Warp.BreachStage.CLOSING, 100, 7, 5);
        ins.told(CHASER, HOST, Warp.BreachStage.GOT_AWAY, 300, 7, 5);
        assertEquals(Warp.BreachStage.GOT_AWAY, open(ins, 310).get(0).stage());
        assertEquals(300, open(ins, 310).get(0).tornAt());
        assertEquals(1, open(ins, 300 + FarHullSight.AWAY_TICKS).size());
        assertTrue(open(ins, 301 + FarHullSight.AWAY_TICKS).isEmpty());
    }
}
