package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 as the owner ordered it on 2026-12-29: a guest flies at the Movie's berth beside the host, moved out from
 * everybody there, not 400 m off the bubble.
 */
class WarpBerthPlaceTest {

    private static final double EPSILON = 1e-9;

    private static WarpChaseRules.Hull hull(double right, double up, double forward, double breadth, double height,
            double length) {
        return new WarpChaseRules.Hull(new double[] {right, up, forward}, new double[] {breadth, height, length});
    }

    private static boolean apart(WarpChaseRules.Hull a, WarpChaseRules.Hull b) {
        for (int i = 0; i < 3; i++) {
            if (Math.abs(a.centre()[i] - b.centre()[i]) >= (a.size()[i] + b.size()[i]) / 2 + ChaseBerths.ROOM
                    - EPSILON) {
                return true;
            }
        }
        return false;
    }

    @Test
    void aGuestLaidAtHerPlaceNeedsNoFrameThere() {
        // The first live run of the Movie's chase (2026-12-29) stopped the server at the tear's lock: her box laid at
        // the place she is to be put has no frame there, and the anchor asked the missing frame all the same.
        WorldPoint place = new WorldPoint(5_600_000, 128, 5_600_400);
        assertEquals(place, WarpRuntime.laneAnchor(Optional.of(place), null));
    }

    @Test
    void herBoxIsWhereHerOwnAxesPutItInTheLane() {
        // Model +x is her left down the lane; her box's middle 2 m to her left of her anchor and 10 m forward.
        WarpChaseRules.Hull h = WarpChaseRules.hullOf(new double[] {100, 5, -50}, WarpChaseRules.LANE_AXES,
                new double[] {0, 0, 0}, new double[] {30, 20, 95}, new double[] {13, 10, 37.5});
        assertArrayEquals(new double[] {100 - 2, 5, -50 + 10}, h.centre(), EPSILON);
        assertArrayEquals(new double[] {30, 20, 95}, h.size(), EPSILON);
        // Turned a quarter about up: her breadth lies along the lane.
        WarpChaseRules.Hull turned = WarpChaseRules.hullOf(new double[] {0, 0, 0},
                new double[][] {{0, 0, 1}, {0, 1, 0}, {-1, 0, 0}}, new double[] {0, 0, 0},
                new double[] {30, 20, 95}, new double[] {15, 10, 47.5});
        assertArrayEquals(new double[] {95, 20, 30}, turned.size(), EPSILON);
    }

    @Test
    void aLoneGuestFliesAtTheMoviesBerthOffTheHostsMiddle() {
        WarpChaseRules.Hull host = hull(0, 0, 0, 30, 20, 95);
        WarpChaseRules.Hull guest = hull(0, 0, 0, 30, 20, 95);
        double[] rest = ChaseBerths.rest(Warp.Kind.NORMAL, 0, host.size(), 96, 1);
        double[] place = WarpChaseRules.berthPlace(Warp.Kind.NORMAL, 0, 1, 96, host, guest, List.of(host));
        assertArrayEquals(new double[] {rest[0], rest[1], -rest[2]}, place, EPSILON,
                "her berth as the Movie has it, the back axis the other way from its forward; red at 400 m");
        assertTrue(Math.abs(place[2]) < 400 && Math.abs(place[0]) < 400);
    }

    @Test
    void theHostStandingOffTheSlotPointMovesHerBerthWithHim() {
        WarpChaseRules.Hull host = hull(4, -2, 10, 30, 20, 95);
        WarpChaseRules.Hull guest = hull(1, 0, -3, 30, 20, 95);
        double[] rest = ChaseBerths.rest(Warp.Kind.TRANSWARP, 1, host.size(), 96, 1);
        double[] place = WarpChaseRules.berthPlace(Warp.Kind.TRANSWARP, 1, 1, 96, host, guest, List.of(host));
        assertArrayEquals(new double[] {4 + rest[0] - 1, -2 + rest[1], -(10 + rest[2] + 3)}, place, EPSILON);
    }

    /** Five of every way, at berths 0 to 4, each against those before her: no two boxes meet, nor one the host. */
    @Test
    void fiveTogetherNeverMeetAndEachIsMovedOutOnlyAsFarAsSheMustBe() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (double[] size : List.of(new double[] {30, 20, 95}, new double[] {120, 60, 400},
                    new double[] {9, 7, 16})) {
                WarpChaseRules.Hull host = hull(0, 0, 0, size[0], size[1], size[2]);
                List<WarpChaseRules.Hull> there = new ArrayList<>(List.of(host));
                int longest = (int) Math.ceil(ChaseBerths.length(size));
                for (int berth = 0; berth < ChaseBerths.MOST; berth++) {
                    WarpChaseRules.Hull guest = hull(0, 0, 0, size[0], size[1], size[2]);
                    double[] place = WarpChaseRules.berthPlace(kind, berth, 5, longest, host, guest, there);
                    WarpChaseRules.Hull at = hull(place[0], place[1], -place[2], size[0], size[1], size[2]);
                    for (WarpChaseRules.Hull other : there) {
                        assertTrue(apart(at, other), kind + " berth " + berth + " meets a hull, size " + size[2]);
                    }
                    double[] rest = ChaseBerths.rest(kind, berth, host.size(), longest, 5);
                    double[] want = ChaseBerths.clear(rest, size, there.stream()
                            .map(h -> new double[][] {h.centre(), h.size()}).toList());
                    assertArrayEquals(new double[] {want[0], want[1], -want[2]}, place, EPSILON,
                            "the place is ChaseBerths' own, so the picture draws her where she is");
                    there.add(at);
                }
                assertEquals(6, there.size());
            }
        }
    }

    /** A 400 m ship coming to a small one is moved out until she is clear of him, however big she is. */
    @Test
    void aBigShipComingToASmallOneIsMovedClear() {
        WarpChaseRules.Hull host = hull(0, 0, 0, 9, 7, 16);
        WarpChaseRules.Hull guest = hull(0, 0, 0, 120, 60, 400);
        double[] place = WarpChaseRules.berthPlace(Warp.Kind.NORMAL, 2, 1, 400, host, guest, List.of(host));
        assertTrue(apart(hull(place[0], place[1], -place[2], 120, 60, 400), host));
    }
}
