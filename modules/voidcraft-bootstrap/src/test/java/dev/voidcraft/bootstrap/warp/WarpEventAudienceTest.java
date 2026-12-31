package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Who is told a warp event of a ship they are not aboard (ADR-0171 D9, ADR-0148 D5). The event carries where she is,
 * her size and her heading, and a client draws her bubble and her lit hull there: one whose stealth field hides her
 * from a watcher must not be told it, or the warp shows the watcher a ship the cloak hides from them. One who was told
 * of her spin-up is told how it ended, cloaked since or not, so that a picture already begun is not left hanging.
 */
class WarpEventAudienceTest {

    private static final double NEAR = 2_000.0 * 2_000.0;
    private static final double BEYOND = (WarpRuntime.EVENT_RANGE + 1) * (WarpRuntime.EVENT_RANGE + 1);

    @Test
    void aWatcherInRangeWhoCanSeeHerIsTold() {
        assertTrue(WarpRuntime.tellsOfEvent(false, NEAR, false, false));
    }

    @Test
    void aWatcherHerCloakHidesHerFromIsNotTold() {
        assertFalse(WarpRuntime.tellsOfEvent(false, NEAR, true, false), "she is hidden from them");
    }

    @Test
    void herOwnRidersAndThoseOutOfRangeAreNotTold() {
        assertFalse(WarpRuntime.tellsOfEvent(true, NEAR, false, false), "a rider has the tunnel");
        assertFalse(WarpRuntime.tellsOfEvent(true, NEAR, false, true), "a rider, even one told of the spin-up");
        assertFalse(WarpRuntime.tellsOfEvent(false, BEYOND, false, false), "out of range");
    }

    @Test
    void oneToldOfHerSpinUpIsToldHowItEndedEvenIfSheHasCloakedOrMovedOffSince() {
        assertTrue(WarpRuntime.tellsOfEvent(false, NEAR, true, true), "cloaked since her spin-up was told");
        assertTrue(WarpRuntime.tellsOfEvent(false, BEYOND, false, true), "out of range since");
    }

    /**
     * A watcher 2 to 10 km off holds no Valkyrien Skies ship for her, so their client cannot hide the bubble it was
     * shown when she cloaks after her spin-up: the server tells them at once that the spin-up is over (CANCEL, where it
     * was), and lets go of them, so they are never told where and when she left. Her riders are not watchers.
     */
    @Test
    void aWatcherSheCloaksFromAfterHerSpinUpIsToldItIsOverAndNothingMore() {
        java.util.UUID a = new java.util.UUID(0, 1);
        java.util.UUID b = new java.util.UUID(0, 2);
        java.util.UUID rider = new java.util.UUID(0, 3);
        java.util.Set<java.util.UUID> told = java.util.Set.of(a, b, rider);
        assertEquals(java.util.Set.of(a), WarpRuntime.closedByStealth(told, java.util.Set.of(rider),
                id -> !id.equals(b)), "only the watcher she is hidden from now");
        assertEquals(java.util.Set.of(), WarpRuntime.closedByStealth(told, java.util.Set.of(), id -> false));
        // Let go of, she is no longer told of her spin-up: hidden, the departure is withheld from them.
        assertFalse(WarpRuntime.tellsOfEvent(false, NEAR, true, false));
    }

    /**
     * ADR-0186 D4 with ADR-0148: a ship her stealth hides as she goes or comes leaves no wake, so a scanner cannot tell
     * afterwards, once she has dropped her cloak, that a hidden ship left or arrived there. One seen leaves one.
     */
    @Test
    void aShipHiddenAsSheGoesLeavesNoWake() {
        dev.voidcraft.model.ship.ShipKey ship = new dev.voidcraft.model.ship.ShipKey(7);
        dev.voidcraft.domain.warp.WarpLeg leg = new dev.voidcraft.domain.warp.WarpLeg(
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "lane/sol-vael"),
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "system/sol"),
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "system/vael"), 1L, 4.0e16, 0, "Sol",
                "Vael");
        dev.voidcraft.model.space.WorldPoint at = new dev.voidcraft.model.space.WorldPoint(0, 100, 0);
        assertTrue(WarpRuntime.wakeOf(ship, dev.voidcraft.model.warp.Warp.EventKind.DEPART, at,
                java.util.Optional.of(leg), 40, dev.voidcraft.model.warp.Warp.Kind.NORMAL, 5, true).isEmpty(),
                "cloaked as she went: no wake");
        assertEquals(dev.voidcraft.domain.warp.WarpWakes.End.DEPARTED, WarpRuntime.wakeOf(ship,
                dev.voidcraft.model.warp.Warp.EventKind.DEPART, at, java.util.Optional.of(leg), 40,
                dev.voidcraft.model.warp.Warp.Kind.NORMAL, 5, false).orElseThrow().end());
        assertEquals(dev.voidcraft.domain.warp.WarpWakes.End.ARRIVED, WarpRuntime.wakeOf(ship,
                dev.voidcraft.model.warp.Warp.EventKind.ARRIVE, at, java.util.Optional.of(leg), 40,
                dev.voidcraft.model.warp.Warp.Kind.NORMAL, 5, false).orElseThrow().end());
        assertTrue(WarpRuntime.wakeOf(ship, dev.voidcraft.model.warp.Warp.EventKind.CANCEL, at,
                java.util.Optional.of(leg), 40, dev.voidcraft.model.warp.Warp.Kind.NORMAL, 5, false).isEmpty());
    }

    /**
     * ADR-0186: a player sent a picture who is no longer pictured (stepped off, went to another dimension, left) is
     * sent the empty one through the same send as every picture, so their client lets go of it; a picture unchanged
     * since it was sent is not sent again.
     */
    @Test
    void aPlayerNoLongerPicturedIsSentTheEmptyPictureOnce() {
        java.util.UUID stays = new java.util.UUID(0, 1);
        java.util.UUID left = new java.util.UUID(0, 2);
        byte[] picture = {1, 2, 3};
        byte[] none = {9};
        java.util.Map<java.util.UUID, byte[]> sent = new java.util.HashMap<>(java.util.Map.of(stays, picture,
                left, picture));
        java.util.List<String> sends = new java.util.ArrayList<>();
        WarpRuntime.deliverScans(java.util.Map.of(stays, picture), sent, none, (id, bytes) -> {
            sends.add(id + "=" + bytes.length);
            return true;
        });
        assertEquals(java.util.List.of(left + "=1"), sends, "only the one who left, and the empty picture");
        assertEquals(java.util.Set.of(stays), sent.keySet());
    }

    /**
     * ADR-0186: a player who leaves and joins again between two scans had their picture cleared by their client; the
     * next scan sends it again though nothing in it changed.
     */
    @Test
    void aPlayerWhoRelogsIsSentTheirPictureAgain() {
        java.util.UUID pilot = new java.util.UUID(0, 1);
        byte[] picture = {1, 2, 3};
        java.util.Map<java.util.UUID, byte[]> sent = new java.util.HashMap<>();
        java.util.List<java.util.UUID> sends = new java.util.ArrayList<>();
        java.util.function.BiPredicate<java.util.UUID, byte[]> send = (id, bytes) -> sends.add(id);
        WarpRuntime.deliverScans(java.util.Map.of(pilot, picture), sent, new byte[] {9}, send);
        WarpRuntime.forgetScans(sent, pilot);
        WarpRuntime.deliverScans(java.util.Map.of(pilot, picture), sent, new byte[] {9}, send);
        assertEquals(java.util.List.of(pilot, pilot), sends, "sent again after they left and came back");
        WarpRuntime.deliverScans(java.util.Map.of(pilot, picture), sent, new byte[] {9}, send);
        assertEquals(2, sends.size(), "and not again while it does not change");
    }
}
