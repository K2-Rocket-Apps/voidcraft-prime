package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.function.LongFunction;
import org.junit.jupiter.api.Test;

/**
 * Where several ships on one lane come out (the owner, 2026-12-28: seven ships going to warp together "must come out at
 * the far end in the same formation, not inside one another"). Every arrival on a lane was its lane point, and the
 * clearance search looked only at hulls already standing there: ships that dropped out on the same tick were each told
 * the same point was clear, and were all put there, one inside another.
 */
class WarpArrivalsTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final String LANE = "voidcraft:lane/sol-centauri";
    private static final WorldPoint END = new WorldPoint(9_000_000.5, 128.5, 4_000_000.5);
    /** Sideways off the lane. */
    private static final WorldVector SIDE = new WorldVector(-0.6, 0, 0.8);

    @Test
    void anOpeningFollowsTheBodyUntilTheTickTheShipComesOut() {
        WarpArrivals places = new WarpArrivals();
        ShipKey ship = new ShipKey(8);
        LongFunction<Optional<WorldPoint>> orbit = t -> Optional.of(END.plus(new WorldVector(25 * t, 0, 0)));
        LongFunction<Optional<WorldVector>> heading = t -> Optional.of(
                new WorldVector(Math.cos(t / 100.0), 0, Math.sin(t / 100.0)));
        for (long left : new long[] {48, 25, 1}) {
            var door = places.opening(ship, LANE, left, orbit, heading).orElseThrow();
            assertEquals(0, door.at().distanceTo(orbit.apply(left).orElseThrow()), 0.01);
            assertEquals(heading.apply(left).orElseThrow(), door.along());
        }
    }

    @Test
    void twoOpeningsKeepTheFormationAtTheFarEnd() {
        WarpArrivals places = new WarpArrivals();
        for (int side : new int[] {-1, 1}) {
            ShipKey ship = new ShipKey(2 + side);
            WorldVector offset = SIDE.scaled(side * 60);
            places.inGroup(ship, LANE, offset);
            var door = places.opening(ship, LANE, 48, t -> Optional.of(END), t -> Optional.of(SIDE)).orElseThrow();
            assertEquals(END.plus(offset), door.at());
        }
    }

    /** An Endeavour's box round where she is put: 29 by 25 by 57. */
    private static WorldAabb box(WorldPoint at) {
        return new WorldAabb(SPACE, new WorldPoint(at.x() - 14.5, at.y(), at.z() - 28.5),
                new WorldPoint(at.x() + 14.5, at.y() + 25, at.z() + 28.5));
    }

    private static final Function<WorldPoint, WorldAabb> BOX = WarpArrivalsTest::box;

    @Test
    void aShipOfAGroupComesOutInHerPlaceInItNotWhereSheLeftFrom() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey leader = new ShipKey(1);
        ShipKey second = new ShipKey(2);
        arrivals.departed(leader, LANE, new WorldPoint(0, 64, 0));
        arrivals.departed(second, LANE, new WorldPoint(300, 64, 0));
        arrivals.inGroup(second, LANE, new WorldVector(-170, 27, -85));
        assertEquals(new WorldPoint(END.x() - 170, END.y() + 27, END.z() - 85),
                arrivals.formationPoint(second, LANE, END));
        assertEquals(END, arrivals.formationPoint(leader, LANE, END), "the leader at the lane point");
        assertEquals(END, arrivals.formationPoint(second, "voidcraft:lane/other", END), "another lane, no place");
        arrivals.forget(second);
        arrivals.forget(leader);
        assertTrue(arrivals.isEmpty(), "her place is let go with her arrival");
    }

    @Test
    void oneShipComesOutAtHerLanePointAsBefore() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey ship = new ShipKey(1);
        arrivals.departed(ship, LANE, new WorldPoint(600.5, 64, 40_014.5));
        assertEquals(END, arrivals.formationPoint(ship, LANE, END));
        assertEquals(END, arrivals.choose(ship, LANE, END, SIDE, BOX, nothing -> false));
        // Never told where she left (a restart in transit): the lane point too.
        WarpArrivals fresh = new WarpArrivals();
        assertEquals(END, fresh.choose(new ShipKey(2), LANE, END, SIDE, BOX, nothing -> false));
    }

    @Test
    void sevenThatLeftTogetherComeOutInTheirFormationWhateverTheOrder() {
        Map<ShipKey, WorldPoint> left = new LinkedHashMap<>();
        double[][] arrowhead = {{0, 0, 0}, {90, 12, 60}, {-90, 12, 60}, {180, -12, 120}, {-180, -12, 120},
            {270, 12, 180}, {-270, 12, 180}};
        for (int i = 0; i < arrowhead.length; i++) {
            left.put(new ShipKey(40 + i), new WorldPoint(600.5 + arrowhead[i][0], 65 + arrowhead[i][1],
                    40_014.5 + arrowhead[i][2]));
        }
        for (long seed = 0; seed < 20; seed++) {
            WarpArrivals arrivals = new WarpArrivals();
            left.forEach((ship, from) -> arrivals.departed(ship, LANE, from));
            List<ShipKey> order = new ArrayList<>(left.keySet());
            Collections.shuffle(order, new Random(seed));
            Map<ShipKey, WorldPoint> out = new LinkedHashMap<>();
            // All on the same tick: nothing stands there yet, and none has been moved.
            for (ShipKey ship : order) {
                out.put(ship, arrivals.choose(ship, LANE, END, SIDE, BOX, nothing -> false));
            }
            for (ShipKey a : left.keySet()) {
                for (ShipKey b : left.keySet()) {
                    WorldPoint wantShift = minus(left.get(a), left.get(b));
                    WorldPoint shift = minus(out.get(a), out.get(b));
                    assertEquals(wantShift.x(), shift.x(), 1e-6, () -> a + " " + b);
                    assertEquals(wantShift.y(), shift.y(), 1e-6, () -> a + " " + b);
                    assertEquals(wantShift.z(), shift.z(), 1e-6, () -> a + " " + b);
                    if (!a.equals(b)) {
                        assertFalse(WarpArrivals.overlap(box(out.get(a)), box(out.get(b))), () -> a + " " + b);
                    }
                }
            }
            // The group's own place on the lane does not depend on which of them came out first.
            assertEquals(END, out.get(new ShipKey(40)));
        }
    }

    @Test
    void theGroupKeepsItsFormationWhenItsFirstShipIsOutAndLetGoBeforeTheOthersArrive() {
        // Review, 2026-12-28: a place is let go ARRIVAL_HOLD_TICKS after its ship stands in it. The group's first ship
        // (dropped out early, or simply first out by a few seconds) was then forgotten with where she left from, and
        // the others came out round the next lowest key instead: every one of them shifted, or stepped aside 400 m.
        double[][] arrowhead = {{0, 0, 0}, {90, 12, 60}, {-90, 12, 60}, {180, -12, 120}};
        WarpArrivals arrivals = new WarpArrivals();
        List<ShipKey> ships = new ArrayList<>();
        for (int i = 0; i < arrowhead.length; i++) {
            ShipKey ship = new ShipKey(40 + i);
            ships.add(ship);
            arrivals.departed(ship, LANE, new WorldPoint(600.5 + arrowhead[i][0], 65 + arrowhead[i][1],
                    40_014.5 + arrowhead[i][2]));
        }
        assertEquals(END, arrivals.choose(ships.get(0), LANE, END, SIDE, BOX, nothing -> false));
        // She stands there now, and her place is let go: the world's own hulls answer for her from here on.
        WorldAabb standing = box(END);
        arrivals.forget(ships.get(0));
        for (int i = 1; i < ships.size(); i++) {
            WorldPoint out = arrivals.choose(ships.get(i), LANE, END, SIDE, BOX,
                    candidate -> WarpArrivals.overlap(candidate, standing));
            int index = i;
            assertEquals(new WorldPoint(END.x() + arrowhead[i][0], END.y() + arrowhead[i][1],
                    END.z() + arrowhead[i][2]), out, () -> "ship " + index);
        }
        // Kept only while one of her group is still to come out.
        assertEquals(ships.size(), arrivals.remembered());
        ships.subList(1, ships.size()).forEach(arrivals::forget);
        assertTrue(arrivals.isEmpty(), "nothing is kept once the whole group is out");
    }

    @Test
    void aShipAloneIsLetGoAtOnce() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey ship = new ShipKey(1);
        arrivals.departed(ship, LANE, new WorldPoint(600.5, 64, 40_014.5));
        arrivals.choose(ship, LANE, END, SIDE, BOX, nothing -> false);
        arrivals.forget(ship);
        assertTrue(arrivals.isEmpty());
        // And one still in transit holds nothing for an unrelated ship that left far away and is already out.
        ShipKey far = new ShipKey(2);
        ShipKey near = new ShipKey(3);
        arrivals.departed(far, LANE, new WorldPoint(-30_000.5, 64, 2_000.5));
        arrivals.departed(near, LANE, new WorldPoint(600.5, 64, 40_014.5));
        arrivals.forget(far);
        assertEquals(1, arrivals.remembered(), "the ship out is let go while the other is still in transit");
        arrivals.forget(near);
        assertTrue(arrivals.isEmpty());
    }

    @Test
    void twoThatLeftApartAndReachTheSameLaneEndOnOneTickAreNotPutInsideOneAnother() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey first = new ShipKey(1);
        ShipKey second = new ShipKey(2);
        arrivals.departed(first, LANE, new WorldPoint(600.5, 64, 40_014.5));
        arrivals.departed(second, LANE, new WorldPoint(-30_000.5, 64, 2_000.5));
        WorldPoint a = arrivals.choose(first, LANE, END, SIDE, BOX, nothing -> false);
        WorldPoint b = arrivals.choose(second, LANE, END, SIDE, BOX, nothing -> false);
        assertEquals(END, a);
        // The clearance search's own first step sideways: the first one's place is taken, though she is not there yet.
        assertEquals(new WorldPoint(END.x() - SIDE.x() * WarpRuntime.CLEARANCE_STEP, END.y(),
                END.z() - SIDE.z() * WarpRuntime.CLEARANCE_STEP), b);
        assertFalse(WarpArrivals.overlap(box(a), box(b)));
    }

    @Test
    void aWreckMovesTheOpeningAndHerHullTogetherEvenIfItLeavesBeforeSheArrives() {
        WarpArrivals places = new WarpArrivals();
        ShipKey ship = new ShipKey(3);
        WorldPoint clear = places.choose(ship, LANE, END, SIDE, BOX,
                candidate -> WarpArrivals.overlap(candidate, box(END)));
        assertTrue(clear.distanceTo(END) > 72);
        assertEquals(clear, places.choose(ship, LANE, END, SIDE, BOX, candidate -> false));
    }

    @Test
    void anOpeningIsNotPermissionToFlyInsideAHullThatArrivedLater() {
        WarpArrivals places = new WarpArrivals();
        ShipKey ship = new ShipKey(3);
        WorldPoint clear = places.choose(ship, LANE, END, SIDE, BOX, candidate -> false);
        WorldPoint moved = places.choose(ship, LANE, END, SIDE, BOX,
                candidate -> WarpArrivals.overlap(candidate, box(clear)));
        assertFalse(WarpArrivals.overlap(box(clear), box(moved)));
    }

    @Test
    void aHullStandingInHerPlaceStepsHerAsideButNeverOntoAnotherArrival() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey first = new ShipKey(1);
        ShipKey second = new ShipKey(2);
        arrivals.departed(first, LANE, new WorldPoint(600.5, 64, 40_014.5));
        arrivals.departed(second, LANE, new WorldPoint(600.5 + 90, 76, 40_014.5 + 60));
        WorldPoint step = new WorldPoint(END.x() - SIDE.x() * WarpRuntime.CLEARANCE_STEP, END.y(),
                END.z() - SIDE.z() * WarpRuntime.CLEARANCE_STEP);
        // A wreck stands at the lane point; the first is stepped to the first place aside.
        WorldAabb wreck = box(END);
        WorldPoint a = arrivals.choose(first, LANE, END, SIDE, BOX, candidate -> WarpArrivals.overlap(candidate,
                wreck));
        assertEquals(step, a);
        WorldPoint b = arrivals.choose(second, LANE, END, SIDE, BOX, candidate -> WarpArrivals.overlap(candidate,
                wreck));
        assertFalse(WarpArrivals.overlap(box(b), wreck));
        assertFalse(WarpArrivals.overlap(box(b), box(a)));
    }

    @Test
    void aShipForgottenGivesBackHerPlace() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey first = new ShipKey(1);
        ShipKey second = new ShipKey(2);
        arrivals.departed(first, LANE, new WorldPoint(600.5, 64, 40_014.5));
        arrivals.departed(second, LANE, new WorldPoint(-30_000.5, 64, 2_000.5));
        arrivals.choose(first, LANE, END, SIDE, BOX, nothing -> false);
        arrivals.forget(first);
        // Once she stands there herself, the world's own hulls answer for her place.
        assertEquals(END, arrivals.choose(second, LANE, END, SIDE, BOX, nothing -> false));
        assertFalse(arrivals.isEmpty());
        arrivals.forget(second);
        assertTrue(arrivals.isEmpty());
    }

    private static WorldPoint minus(WorldPoint a, WorldPoint b) {
        return new WorldPoint(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    /** A guest who flew out of the bubble's edge comes out alone at her own point, by nobody's place. */
    @Test
    void oneWhoLeftHerGroupAloneComesOutAtHerLanePoint() {
        WarpArrivals arrivals = new WarpArrivals();
        ShipKey first = new ShipKey(1);
        ShipKey her = new ShipKey(2);
        arrivals.departed(first, LANE, new WorldPoint(0, 128, 0));
        arrivals.departed(her, LANE, new WorldPoint(100, 128, 0));
        arrivals.inGroup(her, LANE, new WorldVector(40, 0, -30));
        arrivals.alone(her);
        assertEquals(END, arrivals.formationPoint(her, LANE, END), "not her place, not where she left beside him");
        assertEquals(END, arrivals.formationPoint(first, LANE, END), "the others' places are their own");
    }
}
