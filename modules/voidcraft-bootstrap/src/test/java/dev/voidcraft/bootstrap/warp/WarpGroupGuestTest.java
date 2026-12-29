package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 C4: a guest comes into her host's group by a second door, after the snap, at a fixed place. */
class WarpGroupGuestTest {

    private static final ShipKey HOST = new ShipKey(9);
    private static final ShipKey MATE = new ShipKey(10);
    private static final ShipKey GUEST = new ShipKey(12);
    private static final ShipKey SECOND = new ShipKey(13);
    private static final String LANE = "voidcraft:lane/a-b";
    private static final WorldPoint HERE = new WorldPoint(0, 0, 0);
    private static final double[] BEHIND = {0, 0, 455};

    @Test
    void aHostAloneLeadsTheGroupHerGuestComesInto() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST,
                BubbleSlots.Side.BEHIND, BEHIND, 40, 30, 900);
        assertEquals(HOST, group.leader());
        assertEquals(0, group.place(HOST));
        assertEquals(1, group.place(GUEST));
        assertEquals(java.util.OptionalLong.of(300), group.snap(), "his snap, long gone");
        assertArrayEquals(BEHIND, group.offsetOf(GUEST, 1), 1e-9);
        assertEquals(Optional.of(BubbleSlots.Side.BEHIND), group.side(GUEST));
        assertEquals(Optional.empty(), group.side(HOST));
        assertEquals(Optional.of(group), groups.of(GUEST));
        assertEquals(Optional.of(group), groups.of(HOST));
    }

    @Test
    void aGuestMovesNobodyAlreadyInTheBubble() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.engaged(HOST, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 100);
        groups.engaged(MATE, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 101);
        group.went(HOST, 300);
        double[] mateBefore = group.offsetOf(MATE, 1);
        groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST, BubbleSlots.Side.ABOVE,
                new double[] {0, 450, 20}, 200, 150, 900);
        assertArrayEquals(mateBefore, group.offsetOf(MATE, 1), 1e-9);
        assertEquals(2, group.place(GUEST), "the lowest free place");
        assertEquals(3, group.members().size());
    }

    @Test
    void sheLeavesTheFormationSheChasedInAndItKeepsItsPlaces() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group chasers = groups.engaged(GUEST, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 100);
        groups.engaged(SECOND, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 101);
        groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 50, GUEST, BubbleSlots.Side.BEHIND, BEHIND, 40, 30,
                900);
        assertEquals(List.of(SECOND), chasers.members());
        assertEquals(1, chasers.place(SECOND));
    }

    @Test
    void guestsArePlacedBesideTheGuestsOnTheirSide() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST,
                BubbleSlots.Side.BEHIND, BEHIND, 40, 30, 900);
        groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, SECOND, BubbleSlots.Side.ABOVE,
                new double[] {0, 450, 20}, 30, 25, 900);
        assertEquals(List.of(new BubbleSlots.Placed(BubbleSlots.Side.BEHIND, 0, 30)),
                group.placed(BubbleSlots.Side.BEHIND));
        assertEquals(List.of(new BubbleSlots.Placed(BubbleSlots.Side.ABOVE, 0, 25)),
                group.placed(BubbleSlots.Side.ABOVE));
        assertEquals(List.of(), group.placed(BubbleSlots.Side.BELOW));
        assertEquals(1, group.guestsOn(BubbleSlots.Side.BEHIND));
    }

    @Test
    void theBubblesBoxIsTheHullsThatFormedIt() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST,
                BubbleSlots.Side.BEHIND, BEHIND, 40, 30, 900);
        BubbleSlots.Box box = group.box();
        assertEquals(-20, box.minRight(), 1e-9);
        assertEquals(20, box.maxRight(), 1e-9);
        assertEquals(20, box.maxBack(), 1e-9, "made by the hulls that formed it, not its guests");
    }

    @Test
    void aGuestComesOutOnHerBeatAfterHerHost() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST,
                BubbleSlots.Side.BEHIND, BEHIND, 40, 30, 900);
        group.ends(5_000);
        assertEquals(java.util.OptionalLong.of(5_000 + WarpGroups.dropBeatTicks(Warp.Kind.NORMAL, 1)),
                group.endFor(GUEST));
        double[] out = group.offsetOf(GUEST, WarpGroups.ARRIVAL_SPREAD);
        assertEquals(455 * (0.6 + 0.4 * WarpGroups.ARRIVAL_SPREAD), out[2], 1e-9, "farther apart coming out");
    }

    @Test
    void aGroupWithAGuestTakesNoNewEngage() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 300, GUEST,
                BubbleSlots.Side.BEHIND, BEHIND, 40, 30, 900);
        WarpGroups.Group other = groups.engaged(SECOND, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 905);
        assertFalse(other == group);
        assertTrue(group.isGuest(GUEST));
        assertFalse(group.isGuest(HOST));
    }
}
