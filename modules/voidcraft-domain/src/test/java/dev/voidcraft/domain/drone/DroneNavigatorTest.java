package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec section 12: bounded, resumable, cached drone navigation over the ship's airspace. */
class DroneNavigatorTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    @Test
    void activeRegionsBelongToImmutableRequestsAndCannotReuseAnUnrestrictedCachedPath() {
        BlockRegion shaft = BlockRegion.between(new BlockCell(52, 0, -3), new BlockCell(59, 10, 3));
        for (boolean limp : List.of(false, true)) {
            DroneRig.Airspace air = new DroneRig.Airspace();
            DroneNavigator nav = new DroneNavigator(air);
            BlockCell start = new BlockCell(0, 3, 0), target = new BlockCell(120, 3, 0);
            var plain = new DroneNavigator.Request(SHIP, start, target, ComponentGrade.CAPITAL, true, limp)
                    .arrivingAt(new ModelPoint(121, 3.5, 1)).withBlockedCell(new BlockCell(200, 0, 0)).ownedBy(7);
            var original = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, plain, 1)).path();
            DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, limp);
            assertTrue(DroneTraffic.intersects(plain.position(start), plain.position(target), body, shaft));
            List<BlockRegion> mutable = new ArrayList<>(List.of(shaft));
            var restricted = plain.avoiding(mutable).ownedBy(7).withBlockedCell(new BlockCell(200, 0, 0))
                    .startingAt(start);
            mutable.clear();
            assertEquals(List.of(shaft), restricted.reservedRegions());
            assertEquals(plain.arrival(), restricted.arrival());
            assertThrows(UnsupportedOperationException.class, () -> restricted.reservedRegions().clear());
            var detour = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, restricted, 501)).path();
            for (int i = 0; i < detour.size(); i++) {
                assertFalse(DroneTraffic.intersects(restricted.position(detour.get(Math.max(0, i - 1))),
                        restricted.position(detour.get(i)), body, shaft), "every coarse/fine segment clears the body");
            }
            assertEquals(plain, restricted.avoiding(List.of()));
            var restored = assertInstanceOf(DroneNavigator.Plan.Found.class,
                    finish(nav, restricted.avoiding(List.of()), 1001)).path();
            assertEquals(original, restored, "a temporary reservation must not become world collision history");
            assertThrows(IllegalArgumentException.class,
                    () -> plain.avoiding(Collections.nCopies(DroneNavigator.MAX_RESERVED_REGIONS + 1, shaft)));
        }
    }

    @Test
    void physicalArrivalIsCheckedEvenWhenTheDestinationCellCentreIsClear() {
        DroneNavigator nav = new DroneNavigator(new DroneRig.Airspace());
        BlockCell target = new BlockCell(6, 0, 0);
        BlockRegion ceiling = BlockRegion.between(new BlockCell(4, 2, -3), new BlockCell(10, 2, 3));
        ModelPoint arrival = new ModelPoint(6.5, 1, .5);
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        assertFalse(DroneTraffic.intersects(target.centreInModel(), target.centreInModel(), body, ceiling));
        assertTrue(DroneTraffic.intersects(arrival, arrival, body, ceiling));
        var cellCentre = new DroneNavigator.Request(SHIP, ORIGIN, target, ComponentGrade.CAPITAL, true)
                .avoiding(List.of(ceiling));
        assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, cellCentre, 1));
        assertInstanceOf(DroneNavigator.Plan.Unreachable.class, finish(nav, cellCentre.arrivingAt(arrival), 501));
    }

    @Test
    void aFractionalEscapeDoesNotRoundBackIntoAShaftAndUnknownDepartureStaysPending() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        DroneNavigator nav = new DroneNavigator(air);
        BlockRegion shaft = BlockRegion.between(new BlockCell(5, 30, -89), new BlockCell(8, 51, -86));
        ModelPoint escaped = new ModelPoint(6.5, 43.5, -90.74);
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        assertFalse(DroneTraffic.intersects(escaped, escaped, body, shaft));
        assertTrue(DroneTraffic.intersects(escaped, escaped.containingCell().centreInModel(), body, shaft));
        var request = new DroneNavigator.Request(SHIP, escaped.containingCell(), new BlockCell(6, 41, -78),
                ComponentGrade.CAPITAL, true).avoiding(List.of(shaft)).arrivingAt(new ModelPoint(7, 41.5, -77));
        var first = nav.departureAvoiding(request, escaped, new TickStamp(1));
        assertTrue(first.isPresent());
        assertFalse(DroneTraffic.intersects(escaped, first.orElseThrow().centreInModel(), body, shaft));
        air.unknown.add(escaped.containingCell());
        air.revision++;
        assertTrue(nav.departureAvoiding(request, escaped, new TickStamp(2)).isEmpty(),
                "unobserved geometry is not a blocked return route");
        air.unknown.clear();
        air.revision++;
        assertTrue(nav.departureAvoiding(request, escaped, new TickStamp(3)).isPresent());
        assertTrue(nav.used(SHIP) <= DroneNavigator.SHIP_NODES_PER_TICK);
    }

    @Test
    void aHoldFlushWithTwoReservationsDepartsThroughTheCornerCell() {
        DroneNavigator nav = new DroneNavigator(new DroneRig.Airspace());
        // The second Bastion bay in use, and the place beside its hatch where a drone that gave way to it hovers.
        BlockRegion shaft = BlockRegion.between(new BlockCell(5, 30, -84), new BlockCell(8, 51, -81));
        BlockRegion hatch = BlockRegion.between(new BlockCell(3, 40, -84), new BlockCell(10, 40, -81));
        ModelPoint hold = new ModelPoint(3.13, 41.93, -81.5);
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        for (BlockRegion region : List.of(shaft, hatch)) {
            assertFalse(DroneTraffic.intersects(hold, hold, body, region), "the hold itself is clear");
        }
        var request = new DroneNavigator.Request(SHIP, hold.containingCell(), new BlockCell(14, 39, -83),
                ComponentGrade.CAPITAL, false).avoiding(List.of(shaft, hatch));
        var from = nav.departureAvoiding(request, hold, new TickStamp(1));
        assertTrue(from.isPresent(), "open space on the free side must be a way out of the hold");
        for (BlockRegion region : List.of(shaft, hatch)) {
            assertFalse(DroneTraffic.intersects(hold, from.orElseThrow().centreInModel(), body, region));
        }
        assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, request.startingAt(from.orElseThrow()), 2));
    }

    @Test
    void aSameCellPhysicalArrivalUsesTheCheckedDetourInsteadOfAnUncheckedDirectConnector() {
        BlockCell obstruction = new BlockCell(0, 0, 2);
        BlockCollisionBox thinShape = new BlockCollisionBox(.4375, 0, .5625, .5, 1, .625);
        DroneAirspace air = (ship, region, now) -> new DroneAirspace.Box() {
            @Override
            public long revision() {
                return 1;
            }

            @Override
            public DroneAirspace.Passage passage(BlockCell cell) {
                return cell.equals(obstruction) ? DroneAirspace.Passage.BLOCKED : DroneAirspace.Passage.OPEN;
            }

            @Override
            public List<BlockCollisionBox> collisionShape(BlockCell cell) {
                return cell.equals(obstruction) ? List.of(thinShape) : List.of();
            }
        };
        DroneNavigator nav = new DroneNavigator(air);
        ModelPoint pose = new ModelPoint(.1, .5, .9), mouth = new ModelPoint(1, .5, 1);
        var request = new DroneNavigator.Request(SHIP, ORIGIN, ORIGIN, ComponentGrade.CAPITAL, true)
                .avoiding(List.of(BlockRegion.between(new BlockCell(-12, -2, -12), new BlockCell(-8, 5, -8))))
                .arrivingAt(mouth);
        assertEquals(DroneNavigator.Clearance.CLEAR,
                nav.sweep(SHIP, pose, ORIGIN.centreInModel(), DroneEnvelope.CAPITAL, new TickStamp(1)));
        assertEquals(DroneNavigator.Clearance.CLEAR,
                nav.sweep(SHIP, mouth, mouth, DroneEnvelope.CAPITAL, new TickStamp(2)));
        assertEquals(DroneNavigator.Clearance.BLOCKED,
                nav.sweep(SHIP, pose, mouth, DroneEnvelope.CAPITAL, new TickStamp(3)));
        BlockCell departure = nav.departureAvoiding(request, pose, new TickStamp(4)).orElseThrow();
        assertEquals(new BlockCell(1, 0, 0), departure);
        var detourRequest = request.startingAt(departure);
        var route = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, detourRequest, 5)).path();
        assertEquals(2, route.size());
        ModelPoint from = pose;
        for (BlockCell cell : route) {
            ModelPoint to = detourRequest.position(cell);
            assertEquals(DroneNavigator.Clearance.CLEAR,
                    nav.sweep(SHIP, from, to, DroneEnvelope.CAPITAL, new TickStamp(1001)));
            from = to;
        }
        assertEquals(mouth, from);
    }

    private static DroneNavigator.Plan finish(DroneNavigator navigator, DroneNavigator.Request request, long tick) {
        DroneNavigator.Plan result = null;
        for (long now = tick; now < tick + 500; now++) {
            result = navigator.plan(request, new TickStamp(now));
            assertTrue(navigator.used(request.ship()) <= DroneNavigator.SHIP_NODES_PER_TICK);
            assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
            if (!(result instanceof DroneNavigator.Plan.Pending)) {
                return result;
            }
        }
        throw new AssertionError("search did not complete: " + result + " " + navigator.diagnostics(request));
    }

    private static void assertWalkable(List<BlockCell> path, DroneRig.Airspace air, BlockCell target) {
        for (int i = 1; i < path.size(); i++) {
            BlockCell a = path.get(i - 1);
            BlockCell b = path.get(i);
            assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()),
                    "face-adjacent steps");
            assertFalse(air.blocked.contains(b), "never through a solid cell");
        }
        BlockCell end = path.get(path.size() - 1);
        assertEquals(0, new DroneNavigator.Request(SHIP, path.get(0), target).estimate(end),
                "ends aligned with a clear face, before the short final approach");
    }

    /** A solid shell around a cell, radius r (Chebyshev), so nothing reaches it. */
    private static void shell(DroneRig.Airspace air, BlockCell c, int r) {
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) == r) {
                        air.blocked.add(new BlockCell(c.x() + x, c.y() + y, c.z() + z));
                    }
                }
            }
        }
        air.revision++;
    }

    @Test
    void preservesRealShipyardCoordinatesAndStopsFaceOn() {
        DroneNavigator nav = new DroneNavigator(new DroneRig.Airspace());
        BlockCell yard = new BlockCell(-28_000_012, 39, 28_000_614);
        BlockCell target = yard.offset(8, 0, 0);
        for (ComponentGrade grade : ComponentGrade.throughCapital()) { // drones stay three-class (ADR-0174 D4)
            var work = new DroneNavigator.Request(SHIP, yard, target, grade, false);
            var path = assertInstanceOf(DroneNavigator.Plan.Found.class, nav.plan(work, new TickStamp(1))).path();
            assertEquals(yard, path.get(0));
            int standOff = grade == ComponentGrade.CAPITAL ? 3 : 2;
            assertEquals(target.offset(-standOff, 0, 0), path.get(path.size() - 1));
            var dock = new DroneNavigator.Request(SHIP, yard, target, grade, true);
            var returning = assertInstanceOf(DroneNavigator.Plan.Found.class, nav.plan(dock, new TickStamp(2))).path();
            assertEquals(target, returning.get(returning.size() - 1));
        }
    }

    @Test
    void classEnvelopeRejectsSmallApertureAndInvalidatesNeighbourBox() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        DroneNavigator nav = new DroneNavigator(air);
        BlockCell target = ORIGIN.offset(12, 0, 0);
        var capital = new DroneNavigator.Request(SHIP, ORIGIN, target, ComponentGrade.CAPITAL, false);
        var first = assertInstanceOf(DroneNavigator.Plan.Found.class, nav.plan(capital, new TickStamp(1))).path();
        BlockCell near = new BlockCell(7, 0, 0);
        assertTrue(first.contains(near));
        air.block(near.offset(1, 0, -1)); // crosses an eight-cell section boundary, misses the centreline
        assertTrue(nav.clearStep(SHIP, near, ComponentGrade.LIGHT, new TickStamp(2)));
        assertFalse(nav.clearStep(SHIP, near, ComponentGrade.STANDARD, new TickStamp(2)));
        assertFalse(nav.clearStep(SHIP, near, ComponentGrade.CAPITAL, new TickStamp(2)));
        BlockCell other = near.offset(0, 0, 9);
        air.block(other.offset(2, 0, 0));
        assertTrue(nav.clearStep(SHIP, other, ComponentGrade.STANDARD, new TickStamp(3)));
        assertFalse(nav.clearStep(SHIP, other, ComponentGrade.CAPITAL, new TickStamp(3)),
                "the Capital yaw sweep reaches more than 1.5 m from the body centre");
        var again = assertInstanceOf(DroneNavigator.Plan.Found.class, nav.plan(capital, new TickStamp(3))).path();
        assertFalse(again.contains(near));
    }

    @Test
    void deployedCapitalNeedsMoreSpaceThanItsNormalFlightPoseAndItsLimpHangsLower() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        DroneNavigator nav = new DroneNavigator(air);
        BlockCell station = ORIGIN.offset(0, 2, 0);
        air.block(station.offset(2, 1, 2));
        assertTrue(nav.clearStep(SHIP, station, ComponentGrade.CAPITAL, new TickStamp(1)));
        assertFalse(nav.canWork(SHIP, ORIGIN, station.centreInModel(), ComponentGrade.CAPITAL, new TickStamp(1)));
        air.open(station.offset(2, 1, 2));
        air.block(station.offset(0, -2, 0));
        var centre = station.centreInModel();
        assertTrue(nav.clearSweep(SHIP, centre, centre, DroneEnvelope.CAPITAL, new TickStamp(2)));
        assertFalse(nav.clearSweep(SHIP, centre, centre, DroneEnvelope.CAPITAL_LIMP, new TickStamp(2)));
    }

    @Test
    @DisplayName("finds a path through the one gap in a wall")
    void throughTheGap() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        for (int y = -10; y <= 10; y++) {
            for (int z = -10; z <= 10; z++) {
                if (!((y == 4 || y == 5) && Math.abs(z - 4) <= 1)) {
                    air.blocked.add(new BlockCell(5, y, z));
                }
            }
        }
        DroneNavigator nav = new DroneNavigator(air);
        BlockCell target = new BlockCell(10, 0, 0);
        DroneNavigator.Plan plan = finish(nav, new DroneNavigator.Request(SHIP, ORIGIN, target), 1);
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class, plan).path();
        assertWalkable(path, air, target);
        assertTrue(path.contains(new BlockCell(5, 4, 4)));
    }

    @Test
    @DisplayName("an enclosed start exhausts its known component across bounded request slices")
    void budgetAndResume() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        BlockCell target = new BlockCell(12, 0, 0);
        shell(air, ORIGIN, 6);
        DroneNavigator nav = new DroneNavigator(air);
        DroneNavigator.Request request = new DroneNavigator.Request(SHIP, ORIGIN, target);
        int pending = 0;
        DroneNavigator.Plan plan = nav.plan(request, new TickStamp(1));
        for (long t = 2; plan instanceof DroneNavigator.Plan.Pending && t < 500; t++) {
            assertTrue(nav.used(SHIP) <= DroneNavigator.SHIP_NODES_PER_TICK);
            pending++;
            plan = nav.plan(request, new TickStamp(t));
        }
        assertTrue(pending >= 2, "the search spanned several ticks: " + pending);
        DroneNavigator.Plan.Unreachable none = assertInstanceOf(DroneNavigator.Plan.Unreachable.class, plan);
        assertFalse(none.unknownSeen());
        assertEquals(DroneNavigator.FailureReason.NO_ROUTE, none.reason());
        assertTrue(nav.nodesExpanded() <= DroneNavigator.MAX_NODES_PER_SEARCH + DroneNavigator.SHIP_NODES_PER_TICK);
        assertEquals(0, nav.searchesInProgress());
    }

    @Test
    @DisplayName("five hungry ships receive progress without the first caller monopolizing the server")
    void serverBudget() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        BlockCell target = new BlockCell(12, 0, 0);
        shell(air, ORIGIN, 6);
        DroneNavigator nav = new DroneNavigator(air);
        TickStamp now = new TickStamp(5);
        for (long ship = 1; ship <= 5; ship++) {
            nav.plan(new DroneNavigator.Request(new ShipKey(ship), ORIGIN, target), now);
        }
        assertTrue(nav.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
        int fifth = nav.used(new ShipKey(5));
        assertTrue(fifth > 0, "ship five receives a quantum in the same fixed caller order");
        assertTrue(fifth <= DroneSearchSchedule.QUANTUM);
        nav.plan(new DroneNavigator.Request(new ShipKey(5), ORIGIN, target), new TickStamp(6));
        assertTrue(nav.used(new ShipKey(5)) > 0, "its turn also comes next tick");
        assertTrue(nav.used(new ShipKey(5)) <= DroneNavigator.SHIP_NODES_PER_TICK);
    }

    @Test
    @DisplayName("a repeated question is answered from cache until a block lands on the path, then replanned")
    void cacheAndInvalidation() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        DroneNavigator nav = new DroneNavigator(air);
        BlockCell target = new BlockCell(9, 0, 0);
        DroneNavigator.Request request = new DroneNavigator.Request(SHIP, ORIGIN, target);
        List<BlockCell> first = ((DroneNavigator.Plan.Found) nav.plan(request, new TickStamp(1))).path();
        long expanded = nav.nodesExpanded();
        List<BlockCell> again = ((DroneNavigator.Plan.Found) nav.plan(request, new TickStamp(2))).path();
        assertEquals(first, again);
        assertEquals(1, nav.cacheHits());
        assertEquals(expanded, nav.nodesExpanded(), "a cache hit expands nothing");

        BlockCell placed = first.get(first.size() / 2);
        air.block(placed);
        assertFalse(nav.clear(SHIP, first, 0, new TickStamp(3)), "a flying drone sees the new block ahead");
        List<BlockCell> replanned = ((DroneNavigator.Plan.Found) nav.plan(request, new TickStamp(3))).path();
        assertFalse(replanned.contains(placed));
        assertWalkable(replanned, air, target);
        assertEquals(1, nav.cacheHits());
    }

    @Test
    @DisplayName("unread airspace waits without becoming unreachable, and resumes when the same boxes become ready")
    void unknownIsNotOpen() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        BlockCell target = new BlockCell(8, 0, 0);
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) == 2) {
                        air.unknown.add(new BlockCell(target.x() + x, y, z));
                    }
                }
            }
        }
        DroneNavigator nav = new DroneNavigator(air);
        DroneNavigator.Request request = new DroneNavigator.Request(SHIP, ORIGIN, target);
        DroneNavigator.Plan plan = nav.plan(request, new TickStamp(1));
        for (long t = 2; t <= 10; t++) {
            plan = nav.plan(request, new TickStamp(t));
            assertInstanceOf(DroneNavigator.Plan.Pending.class, plan);
        }
        assertEquals(DroneNavigator.WaitReason.AIRSPACE_UNKNOWN,
                assertInstanceOf(DroneNavigator.Plan.Pending.class, plan).reason());
        air.unknown.clear(); // Readiness may change without a structural revision.
        assertInstanceOf(DroneNavigator.Plan.Found.class, finish(nav, request, 11));
    }
}
