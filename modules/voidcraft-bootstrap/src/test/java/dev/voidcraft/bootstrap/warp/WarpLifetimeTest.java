package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A warp ends for everyone told it began, however it ends (owner's playtest, 2026-12-28): who is told, who is put
 * back aboard after a move, and who is in an empty corridor slot.
 */
class WarpLifetimeTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ShipKey OTHER = new ShipKey(8);
    private static final UUID PILOT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID GUEST = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final long ENGINE = 12;

    // ------------------------------------------------------------------------------------------- the audience

    @Test
    void aShipDeletedInTransitReleasesEveryoneToldUnderHerOldId() {
        WarpAudience audience = new WarpAudience();
        audience.sent(SHIP, ENGINE, true, List.of(PILOT, GUEST), 100);
        // Deleted: the engine no longer knows her id, and nobody stands on her; the ledger still does.
        List<WarpAudience.Release> released = audience.ended(SHIP);
        assertEquals(Set.of(PILOT, GUEST), Set.copyOf(released.stream().map(WarpAudience.Release::player).toList()));
        assertTrue(released.stream().allMatch(r -> r.engineId() == ENGINE && r.ship().equals(SHIP)));
        assertEquals(List.of(), audience.ended(SHIP), "told once");
    }

    @Test
    void oneWhoLeavesAChargingShipIsReleasedAfterTheGraceAndAJumpOnHerDeckIsNot() {
        WarpAudience audience = new WarpAudience();
        assertEquals(List.of(), audience.sent(SHIP, ENGINE, true, List.of(PILOT), 0));
        // A jump: off her for a moment, then aboard again.
        assertEquals(List.of(), audience.sent(SHIP, ENGINE, true, List.of(), 5));
        assertEquals(List.of(), audience.sent(SHIP, ENGINE, true, List.of(PILOT), 10));
        // Stepped off for good.
        assertEquals(List.of(), audience.sent(SHIP, ENGINE, true, List.of(), 45));
        List<WarpAudience.Release> released = audience.sent(SHIP, ENGINE, true, List.of(),
                10 + WarpAudience.GRACE_TICKS);
        assertEquals(List.of(new WarpAudience.Release(PILOT, SHIP, ENGINE)), released);
        assertEquals(List.of(), audience.sent(SHIP, ENGINE, true, List.of(), 200), "released once");
    }

    @Test
    void whenHerWarpEndsHerCrewHaveTheLastRecordAndEveryoneElseToldIsReleased() {
        WarpAudience audience = new WarpAudience();
        audience.sent(SHIP, ENGINE, true, List.of(PILOT, GUEST), 0);
        // The guest was taken elsewhere a moment ago, inside the grace; then she arrives.
        audience.sent(SHIP, ENGINE, true, List.of(PILOT), 20);
        assertEquals(List.of(new WarpAudience.Release(GUEST, SHIP, ENGINE)),
                audience.sent(SHIP, ENGINE, false, List.of(PILOT), 25));
        assertEquals(0, audience.size(SHIP));
        assertEquals(List.of(), audience.ended(SHIP));
    }

    @Test
    void releasesGoUnderTheIdTheyWereToldEvenOnceTheEngineHasForgottenHer() {
        WarpAudience audience = new WarpAudience();
        audience.sent(SHIP, ENGINE, true, List.of(PILOT), 0);
        // The runtime passes the saved id when the adapter no longer has one.
        audience.sent(SHIP, audience.engineIdOf(SHIP), true, List.of(), 1);
        assertEquals(ENGINE, audience.sent(SHIP, audience.engineIdOf(SHIP), true, List.of(),
                WarpAudience.GRACE_TICKS).get(0).engineId());
    }

    @Test
    void twoShipsAreTwoAudiencesAndADisconnectIsForgottenNotTold() {
        WarpAudience audience = new WarpAudience();
        audience.sent(SHIP, ENGINE, true, List.of(PILOT), 0);
        audience.sent(OTHER, 13, true, List.of(GUEST), 0);
        audience.disconnected(PILOT);
        assertEquals(List.of(), audience.ended(SHIP), "a client that left forgets every warp by itself");
        assertEquals(List.of(new WarpAudience.Release(GUEST, OTHER, 13)), audience.ended(OTHER));
    }

    // ------------------------------------------------------------------------------- put back after a move

    private static final BlockRegion HULL = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(19, 9, 59));

    @Test
    void oneWhoDugOutOfHerSoonAfterSheArrivedIsNotPutBack() {
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        // 2026-12-28: put back 5 and 8 s after the move, 11 m from where it had put them, a few metres off her hull.
        double outside = WarpRuntime.outside(HULL, new ModelPoint(10, 13, 30));
        assertEquals(3, outside, 1e-9);
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 100, outside));
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 160, outside));
    }

    @Test
    void oneWhoClimbsOffHerInTheFirstSecondAfterTheMoveIsNotPutBack() {
        // Live finding 2 (warp-up-early, 03:45:49): 14 m off her hull by their own climb inside the first 20 ticks,
        // put back twice. Nothing but the player moves them a few metres off her, however soon after the move.
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 1, 14));
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 10, 14));
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 20, WarpPlacementWatch.OWN_WAY_METRES));
    }

    @Test
    void oneWhoFliesOffAfterTheDropOutIsNeverPutBackAboard() {
        // Review, 2026-12-28: at 96 m a player who dug out after she arrived and flew off was put back up to five
        // times. Sprint-flying for the whole watch reaches about 220 m; the jump's throw was 85 km and more.
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        for (int tick = 1; tick <= WarpPlacementWatch.TICKS; tick++) {
            double flown = Math.min(150, tick * 1.1);
            assertFalse(watch.putBack(SHIP, PILOT, 1_000 + tick, flown), "flown " + flown + " m by tick " + tick);
        }
        WarpPlacementWatch<String> fast = new WarpPlacementWatch<>();
        fast.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        for (int tick = 1; tick <= WarpPlacementWatch.TICKS; tick++) {
            assertFalse(fast.putBack(SHIP, PILOT, 1_000 + tick, tick * 21.6 / 20 * 1.5), "half again sprint flight");
        }
        assertFalse(fast.putBack(SHIP, PILOT, 1_100, WarpPlacementWatch.OWN_WAY_METRES));
        assertEquals(0, fast.tries(SHIP, PILOT));
    }

    @Test
    void oneTheJumpThrewOffIsStillPutBackAFewTimesAtMost() {
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        double dragged = WarpRuntime.outside(HULL, new ModelPoint(10, 5, 85_000));
        assertTrue(watch.putBack(SHIP, PILOT, 1_000 + 5, dragged), "a client dragged along her jump");
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 6, dragged), "not again within the spacing");
        for (int i = 1; i < WarpPlacementWatch.TRIES; i++) {
            assertTrue(watch.putBack(SHIP, PILOT, 1_000 + 5 + i * WarpPlacementWatch.SPACING, dragged));
        }
        assertFalse(watch.putBack(SHIP, PILOT, 1_000 + 190, dragged), "five tries at most");
        assertEquals(WarpPlacementWatch.TRIES, watch.tries(SHIP, PILOT));
        assertEquals(List.of(), watch.ships(1_000 + WarpPlacementWatch.TICKS + 1), "the watch runs out");
    }

    @Test
    void oneTheServerPutOverboardIsNotPutBackAboardByTheWatch() {
        // Live finding 1 (warp-up-late 03:46:51-55, digwarp 03:59:01-04): placed in the corridor, climbed out, fell
        // out of the bubble onto her lane 8,490 km away, and on the next tick the move's watch put them back aboard.
        // The watch's half, in the order WarpRuntime.p8 makes its calls: keepAboard, then checkBubbles (whose fallOut
        // moves them), then keepAboard on the next tick. That fallOut hands its move to putOff at all is
        // WarpPutOffWiringTest's, which reads WarpRuntime's own code; this test cannot see it.
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge", GUEST, "aft"), 1_000);
        assertFalse(watch.putBack(SHIP, PILOT, 1_040, 26), "outside her hull 26 m, by their own climb");
        List<String> done = new ArrayList<>();
        assertTrue(watch.putOff(PILOT, () -> {
            assertFalse(watch.watching(PILOT), "left every watch before the server moves them");
            done.add("overboard");
        }));
        assertEquals(List.of("overboard"), done);
        assertEquals(List.of(SHIP), watch.ships(1_041));
        assertFalse(watch.putBack(SHIP, PILOT, 1_041, 8_490_842), "not read as the jump's throw");
        assertEquals(Set.of(GUEST), watch.riders(SHIP).keySet(), "the rest of her riders are still kept");
        assertTrue(watch.putBack(SHIP, GUEST, 1_041, 5_600_000), "one the jump threw is put back still");
    }

    @Test
    void oneTakenOffOneShipLeavesEveryWatchAndTheLastRiderEndsIt() {
        WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
        watch.begin(SHIP, Map.of(PILOT, "bridge"), 1_000);
        watch.begin(OTHER, Map.of(PILOT, "bridge", GUEST, "aft"), 1_010);
        assertTrue(watch.leave(PILOT));
        assertFalse(watch.watching(PILOT));
        assertEquals(List.of(OTHER), watch.ships(1_011), "her watch ends with her last rider");
        assertFalse(watch.leave(PILOT), "once");
        assertFalse(watch.putOff(PILOT, () -> { }), "a move of one no watch holds is still made");
    }

    @Test
    void theServerAndTheClientTakeTheSameDistanceForATeleport() {
        assertEquals(dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard.TELEPORT_METRES,
                dev.voidcraft.adapter.vs.VsEntityDragging.TELEPORT_METRES);
    }

    @Test
    void insideHerHullIsNoDistanceOutsideIt() {
        assertEquals(0, WarpRuntime.outside(HULL, new ModelPoint(5, 5, 5)), 1e-9);
        assertEquals(0, WarpRuntime.outside(HULL, new ModelPoint(20, 10, 60)), 1e-9, "her far faces");
        assertEquals(5, WarpRuntime.outside(HULL, new ModelPoint(-3, -4, 10)), 1e-9);
    }

    // --------------------------------------------------------------------------------------- corridor slots

    @Test
    void aPointInASlotIsFoundAndOneFarAwayIsNot() {
        WorldPoint slot42 = WarpRuntime.slotPoint(42);
        assertEquals(OptionalInt.of(42), WarpRuntime.slotNear(new WorldPoint(slot42.x() + 300, slot42.y() + 6,
                slot42.z() - 400), WarpRuntime.IN_CORRIDOR_METRES));
        assertEquals(OptionalInt.empty(), WarpRuntime.slotNear(new WorldPoint(slot42.x() + 5_000, slot42.y(),
                slot42.z()), WarpRuntime.IN_CORRIDOR_METRES));
        assertEquals(OptionalInt.empty(), WarpRuntime.slotNear(new WorldPoint(600, 64, 40_000),
                WarpRuntime.IN_CORRIDOR_METRES), "ordinary space");
        assertEquals(OptionalInt.of(0), WarpRuntime.slotNear(WarpRuntime.slotPoint(0), 1));
        assertEquals(OptionalInt.of(WarpRuntime.MAX_SLOTS - 1),
                WarpRuntime.slotNear(WarpRuntime.slotPoint(WarpRuntime.MAX_SLOTS - 1), 1));
    }

    @Test
    void recoveryEndsAWarpOnlyWhenTheEngineHasNoSuchShip() {
        // A slow load is not a deletion: she may yet load, so she is quarantined, not ended (review, 2026-12-28).
        assertTrue(WarpRuntime.provenGone(Optional.of(13L), Optional.of(Set.of(12L, 14L))));
        assertFalse(WarpRuntime.provenGone(Optional.of(13L), Optional.of(Set.of(13L))),
                "the engine has her, unloaded: she is waited for");
        assertFalse(WarpRuntime.provenGone(Optional.empty(), Optional.of(Set.of())),
                "without her saved id nothing is shown");
        assertFalse(WarpRuntime.provenGone(Optional.of(13L), Optional.empty()),
                "an engine that cannot be asked (no ship world) shows nothing gone");
    }

    @Test
    void theDeletionBackstopHandsOverAShipTheEngineHoldsNoLongerOnceAfterTenLooks() {
        // A ship deleted with the engine's own command (/vs delete) mid-warp: the once-a-second look in
        // WarpRuntime.lookForDeleted, with its real predicate, over WarpLostShips' real count.
        WarpLostShips lost = new WarpLostShips();
        Map<ShipKey, Long> tracked = Map.of(SHIP, ENGINE, OTHER, ENGINE + 1);
        Optional<Set<Long>> afterDelete = Optional.of(Set.of(ENGINE + 1));
        List<ShipKey> warping = List.of(SHIP, OTHER);
        for (int look = 1; look < WarpLostShips.LOOKS; look++) {
            assertEquals(List.of(), lost.look(warping,
                    key -> WarpRuntime.held(Optional.ofNullable(tracked.get(key)), afterDelete)), "look " + look);
        }
        assertEquals(List.of(SHIP), lost.look(warping,
                key -> WarpRuntime.held(Optional.ofNullable(tracked.get(key)), afterDelete)), "the tenth look");
        assertEquals(List.of(), lost.look(warping,
                key -> WarpRuntime.held(Optional.ofNullable(tracked.get(key)), afterDelete)), "named once");
    }

    @Test
    void theDeletionBackstopDeletesNobodyWhileTheEngineCannotBeAsked() {
        // Review, 2026-12-28: an empty id set while the ship world is null read as "every ship gone", and ten
        // seconds of it would have handed every ship at warp to the adapter as deleted.
        WarpLostShips lost = new WarpLostShips();
        for (int look = 0; look < 5 * WarpLostShips.LOOKS; look++) {
            assertEquals(List.of(), lost.look(List.of(SHIP), key -> WarpRuntime.held(Optional.of(ENGINE),
                    Optional.empty())));
        }
        assertTrue(WarpRuntime.held(Optional.empty(), Optional.of(Set.of())),
                "one the adapter no longer tracks is not looked for");
        assertFalse(WarpRuntime.held(Optional.of(ENGINE), Optional.of(Set.of())));
    }

    @Test
    void theWayHerCrewChoseOutlivesHerUnloadingAndARestart() {
        // Review, 2026-12-28: an idle ship not active (unloaded, or not loaded yet after a restart) lost her record,
        // and with it Transwarp, every sweep. Forgotten only when she cannot come back.
        Optional<Long> saved = Optional.of(ENGINE);
        for (dev.voidcraft.model.warp.Warp.Kind kind : List.of(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP,
                dev.voidcraft.model.warp.Warp.Kind.RIPTIDE)) {
            assertFalse(WarpRuntime.forgetIdle(kind, saved, Optional.of(Set.of(ENGINE))), kind + ": unloaded");
            assertFalse(WarpRuntime.forgetIdle(kind, saved, Optional.empty()), kind + ": the engine not asked yet");
            assertTrue(WarpRuntime.forgetIdle(kind, saved, Optional.of(Set.of(ENGINE + 1))), kind + ": deleted");
            assertTrue(WarpRuntime.forgetIdle(kind, Optional.empty(), Optional.of(Set.of(ENGINE))),
                    kind + ": no identity names her");
        }
        assertTrue(WarpRuntime.forgetIdle(dev.voidcraft.model.warp.Warp.Kind.NORMAL, saved,
                Optional.of(Set.of(ENGINE))), "an ordinary record holds nothing chosen and is forgotten as before");
    }

    @Test
    void spaceOpensAtTheFarEndOnlyOnceNoHazardAheadCanChangeHerComingOut() {
        // Review, 2026-12-28: told 2.4 s out and then dragged or interdicted, the far end saw a crack for 8 s and
        // nothing, and her real arrival none. Hazards are planned before she meets them (WarpHazards.crossed fires
        // one when her run passes its permille), so the last one is known.
        List<dev.voidcraft.domain.warp.WarpHazards.Planned> plan = new ArrayList<>();
        for (dev.voidcraft.domain.warp.WarpHazards.Kind kind : dev.voidcraft.domain.warp.WarpHazards.Kind.values()) {
            plan.clear();
            plan.add(new dev.voidcraft.domain.warp.WarpHazards.Planned(new dev.voidcraft.domain.warp.WarpHazards.Spec(
                    "h", "voidcraft:lane", kind, kind == dev.voidcraft.domain.warp.WarpHazards.Kind.TURBULENCE
                            || kind == dev.voidcraft.domain.warp.WarpHazards.Kind.DRAG ? 50 : 0,
                    java.util.OptionalInt.empty()), 980));
            boolean changes = kind != dev.voidcraft.domain.warp.WarpHazards.Kind.DISCLOSE;
            assertEquals(changes, WarpRuntime.changesHerComingOutAhead(plan, 950), kind + " ahead");
            assertFalse(WarpRuntime.changesHerComingOutAhead(plan, 980), kind + " met at this tick: passed");
            assertFalse(WarpRuntime.changesHerComingOutAhead(plan, 990), kind + " behind her");
        }
        assertFalse(WarpRuntime.changesHerComingOutAhead(List.of(), 0), "a lane with none");
    }
}
