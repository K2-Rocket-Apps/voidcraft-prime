package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ships that go to warp together go as one, in the Movie's places, each on her beat. */
class WarpGroupsTest {

    private static final String LANE = "voidcraft:lane/sol-centauri";
    private static final WorldPoint HERE = new WorldPoint(100, 64, 100);

    private static ShipKey ship(int n) {
        return new ShipKey(100 + n);
    }

    private static WarpGroups.Group engage(WarpGroups groups, int n, long tick, WorldPoint at) {
        return groups.engaged(ship(n), LANE, Warp.Kind.NORMAL, at, 80, 30, tick);
    }

    @Test
    void shipsThatEngageTogetherOnOneLaneAreOneGroupTheFirstLeading() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 1_000, HERE);
        for (int n = 1; n < 7; n++) {
            assertSame(group, engage(groups, n, 1_000 + n * 9, new WorldPoint(100 + n * 90, 64, 100)));
        }
        assertEquals(ship(0), group.leader());
        for (int n = 0; n < 7; n++) {
            assertEquals(n, group.place(ship(n)));
        }
        assertEquals(7, group.members().size());
        assertTrue(groups.of(ship(3)).isPresent());
    }

    @Test
    void anotherLaneAnotherWayLateFarOrAFullGroupIsAGroupOfItsOwn() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group first = engage(groups, 0, 1_000, HERE);
        assertFalse(first == groups.engaged(ship(1), "voidcraft:lane/other", Warp.Kind.NORMAL, HERE, 80, 30, 1_000));
        assertFalse(first == groups.engaged(ship(2), LANE, Warp.Kind.TRANSWARP, HERE, 80, 30, 1_000));
        assertFalse(first == engage(groups, 3, 1_000 + WarpGroups.JOIN_TICKS + 1, HERE), "more than 3 s later");
        assertFalse(first == engage(groups, 4, 1_001, new WorldPoint(100 + 601, 64, 100)), "more than 600 m off");
        assertSame(first, engage(groups, 5, 1_000 + WarpGroups.JOIN_TICKS, new WorldPoint(100 + 599, 64, 100)));
        WarpGroups.Group full = engage(groups, 10, 5_000, HERE);
        for (int n = 11; n < 17; n++) {
            engage(groups, n, 5_000, HERE);
        }
        assertFalse(full == engage(groups, 17, 5_000, HERE), "seven is a full group");
    }

    @Test
    void aGroupWhoseLeaderHasGoneTakesNoMore() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 1_000, HERE);
        group.snapped(1_060);
        assertFalse(group == engage(groups, 1, 1_030, HERE));
    }

    @Test
    void theirPlacesAreTheMoviesInTheLongestShipsLengths() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 0, HERE);
        groups.engaged(ship(1), LANE, Warp.Kind.NORMAL, HERE, 120, 10, 0);
        assertEquals(120, group.unit(), 1e-9, "the longest ship's length");
        double[] second = group.offset(1, 1);
        assertEquals(1.25 * 120, second[0], 1e-9);
        assertEquals(0.16 * 120, second[1], 1e-9);
        assertEquals(0.5 * 120, second[2], 1e-9);
        double[] arriving = group.offset(1, WarpGroups.ARRIVAL_SPREAD);
        assertEquals(1.25 * 120 * 1.7, arriving[0], 1e-9, "they come out in the same shape, wider");
        assertEquals(0.5 * 120 * (0.6 + 0.4 * 1.7), arriving[2], 1e-9);
        assertEquals(0, group.offset(0, 1)[0], 0);
    }

    @Test
    void noTwoHullsAreCloserThanTheirSizesAndTwelveMetres() {
        WarpGroups groups = new WarpGroups();
        // Seven tiny-length but wide hulls: the Movie's places, in their lengths, would put them inside each other.
        WarpGroups.Group group = null;
        for (int n = 0; n < 7; n++) {
            group = groups.engaged(ship(n), LANE, Warp.Kind.NORMAL, HERE, 20, 40, 0);
        }
        for (double spread : new double[] {1, WarpGroups.ARRIVAL_SPREAD}) {
            for (int i = 0; i < 7; i++) {
                for (int j = i + 1; j < 7; j++) {
                    double[] a = group.offset(i, spread);
                    double[] b = group.offset(j, spread);
                    double d = Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2)
                            + Math.pow(a[2] - b[2], 2));
                    assertTrue(d >= 40 + 40 + WarpGroups.GAP_METRES - 1e-6, i + " and " + j + ": " + d);
                }
            }
        }
        // Widened all together: the shape is the same.
        double k = group.offset(1, 1)[0] / (1.25 * 20);
        assertEquals(0.16 * 20 * k, group.offset(1, 1)[1], 1e-9);
        assertEquals(-1.9 * 20 * k, group.offset(6, 1)[0], 1e-9);
    }

    @Test
    void eachShipLeavesAndDropsOutOnHerBeat() {
        assertEquals(0, WarpGroups.leaveBeatTicks(Warp.Kind.NORMAL, 0));
        assertEquals(7 * 3, WarpGroups.leaveBeatTicks(Warp.Kind.NORMAL, 3));
        assertEquals(7 * 3, WarpGroups.leaveBeatTicks(Warp.Kind.TRANSWARP, 3));
        assertEquals(4 * 3, WarpGroups.leaveBeatTicks(Warp.Kind.RIPTIDE, 3));
        assertEquals(12 * 2, WarpGroups.dropBeatTicks(Warp.Kind.NORMAL, 2));
        assertEquals(3 * 2, WarpGroups.dropBeatTicks(Warp.Kind.TRANSWARP, 2));
        assertEquals(8 * 2, WarpGroups.dropBeatTicks(Warp.Kind.RIPTIDE, 2));
    }

    @Test
    void aPlaceIsOnHerRightAboveAndBehindAlongTheLane() {
        // Going south (+z): her right is west (-x).
        WorldPoint at = WarpGroups.at(new WorldPoint(0, 128, 0), new WorldVector(0, 0, 1), new double[] {10, 2, 30});
        assertEquals(-10, at.x(), 1e-9);
        assertEquals(130, at.y(), 1e-9);
        assertEquals(-30, at.z(), 1e-9);
    }

    @Test
    void oneThatLeavesLeavesTheOthersWhereTheyAre() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 0, HERE);
        engage(groups, 1, 0, HERE);
        engage(groups, 2, 0, HERE);
        double[] third = group.offset(2, 1);
        groups.left(ship(1));
        assertTrue(groups.of(ship(1)).isEmpty());
        assertEquals(2, group.place(ship(2)), "her place is kept");
        assertEquals(third[0], group.offset(2, 1)[0], 0);
        groups.left(ship(0));
        assertEquals(List.of(ship(2)), group.members());
        assertEquals(0, group.leaveDelay(ship(2), 0), "with the leader gone she waits for nobody");
        groups.left(ship(2));
        assertTrue(groups.of(ship(2)).isEmpty());
    }

    @Test
    void sheWaitsForTheLeadersSnapThenHerBeat() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 0, HERE);
        engage(groups, 1, 0, HERE);
        engage(groups, 2, 0, HERE);
        assertEquals(Long.MAX_VALUE, group.leaveDelay(ship(2), 60), "the leader has not snapped");
        group.snapped(60);
        assertEquals(14, group.leaveDelay(ship(2), 60));
        assertEquals(0, group.leaveDelay(ship(2), 74));
        assertEquals(0, group.leaveDelay(ship(0), 60));
    }

    @Test
    void theGroupsEndIsTheLeadersAndEachDropsOutOnHerBeatAfterIt() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 0, HERE);
        engage(groups, 1, 0, HERE);
        assertTrue(group.endFor(ship(1)).isEmpty(), "the leader is not in the lane yet");
        group.ends(2_000);
        assertEquals(2_000, group.endFor(ship(0)).getAsLong());
        assertEquals(2_012, group.endFor(ship(1)).getAsLong());
    }

    @Test
    void aGroupGoesAtItsSlowestShipsFactor() {
        // ADR-0185 and the owner's order of 2026-12-29: one group, one speed. The slowest ship sets it, so none of
        // them is flown past what her own coils or core reach, and they still drop out each on her beat.
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 1_000, HERE);
        engage(groups, 1, 1_001, HERE);
        engage(groups, 2, 1_002, HERE);
        assertTrue(group.factor().isEmpty(), "until a ship says her factor, each flies her own");
        group.flies(ship(0), 9);
        assertEquals(9, group.factor().getAsInt());
        group.flies(ship(1), 5);
        group.flies(ship(2), 3);
        assertEquals(3, group.factor().getAsInt(), "the slowest of them");
        assertEquals(3, group.flownAt(ship(0), 9), "the leader goes no faster than the slowest");
        assertEquals(3, group.flownAt(ship(2), 3), "and the slowest at her own");
        assertEquals(5, group.besides(ship(2)).getAsInt(), "the most the slowest could go with the others");
        assertEquals(3, group.besides(ship(0)).getAsInt());
        group.flies(ship(2), 4);
        assertEquals(4, group.factor().getAsInt(), "a factor said again replaces the one before");
    }

    @Test
    void oneThatLeavesNoLongerHoldsTheOthersBack() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 1_000, HERE);
        engage(groups, 1, 1_001, HERE);
        group.flies(ship(0), 8);
        group.flies(ship(1), 2);
        groups.left(ship(1));
        assertEquals(8, group.factor().getAsInt());
        group.flies(ship(1), 1);
        assertEquals(8, group.factor().getAsInt(), "a ship not in it says nothing of its speed");
        assertEquals(8, group.flownAt(ship(0), 8));
    }

    @Test
    void aShipAloneOrNotYetToldFliesHerOwnFactor() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = engage(groups, 0, 1_000, HERE);
        assertEquals(6, group.flownAt(ship(0), 6));
        group.flies(ship(0), 6);
        assertEquals(6, group.flownAt(ship(0), 6));
    }
}
