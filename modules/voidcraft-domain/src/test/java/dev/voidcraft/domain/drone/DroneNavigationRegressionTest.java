package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Issue #803 reproductions over the real navigator and coordinate/model types. */
class DroneNavigationRegressionTest {
    private static final ShipKey SHIP = new ShipKey(17);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static DroneAirspace.Box box(long revision, Function<BlockCell, DroneAirspace.Passage> passage) {
        return new DroneAirspace.Box() {
            @Override
            public long revision() {
                return revision;
            }

            @Override
            public DroneAirspace.Passage passage(BlockCell cell) {
                return passage.apply(cell);
            }
        };
    }

    private static DroneNavigator.Request dock(BlockCell from, BlockCell to) {
        return new DroneNavigator.Request(SHIP, from, to, ComponentGrade.LIGHT, true);
    }

    private static DroneNavigator.Plan finish(DroneNavigator navigator, DroneNavigator.Request request, long first) {
        DroneNavigator.Plan result = null;
        for (long tick = first; tick < first + 800; tick++) {
            result = navigator.plan(request, new TickStamp(tick));
            assertTrue(navigator.used(request.ship()) <= DroneNavigator.SHIP_NODES_PER_TICK);
            assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
            assertTrue(navigator.retainedNodes() <= DroneNavigator.MAX_TOTAL_NODES);
            assertTrue(navigator.retainedBoxes() <= DroneNavigator.MAX_TOTAL_BOXES);
            if (!(result instanceof DroneNavigator.Plan.Pending)) {
                return result;
            }
        }
        throw new AssertionError("search did not complete: " + result + " " + navigator.diagnostics(request));
    }

    @Test
    void validDetourOutsideSixteenBlockMarginIsFoundAndEverySegmentFits() {
        DroneAirspace air = (ship, region, tick) -> box(1, cell -> cell.x() == 5
                && Math.abs(cell.y()) <= 20 && Math.abs(cell.z()) <= 20
                        ? DroneAirspace.Passage.BLOCKED : DroneAirspace.Passage.OPEN);
        DroneNavigator navigator = new DroneNavigator(air);
        var request = dock(ORIGIN, new BlockCell(10, 0, 0));
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 1)).path();
        assertTrue(path.stream().anyMatch(cell -> Math.abs(cell.y()) > 16 || Math.abs(cell.z()) > 16));
        assertEquals(ORIGIN, path.get(0));
        assertEquals(request.target(), path.get(path.size() - 1));
        for (int i = 1; i < path.size(); i++) {
            BlockCell before = path.get(i - 1), after = path.get(i);
            assertEquals(1, Math.abs(before.x() - after.x()) + Math.abs(before.y() - after.y())
                    + Math.abs(before.z() - after.z()));
            assertEquals(DroneNavigator.Clearance.CLEAR, navigator.sweep(SHIP, before.centreInModel(),
                    after.centreInModel(), ComponentGrade.LIGHT, new TickStamp(1_000 + i)));
        }
    }

    @Test
    void capitalUsesCompleteHullExtentForBroadDetourAtRealShipyardCoordinates() {
        BlockCell origin = new BlockCell(-28_000_012, 39, 28_000_614);
        DroneAirspace air = new DroneAirspace() {
            @Override
            public Box read(ShipKey ship, BlockRegion region, TickStamp tick) {
                return box(1, cell -> cell.x() == origin.x() + 6 && Math.abs(cell.y() - origin.y()) <= 80
                        && Math.abs(cell.z() - origin.z()) <= 80 ? Passage.BLOCKED : Passage.OPEN);
            }

            @Override
            public Optional<BlockRegion> bounds(ShipKey ship, TickStamp tick) {
                return Optional.of(BlockRegion.between(origin.offset(6, -80, -80), origin.offset(6, 80, 80)));
            }
        };
        DroneNavigator navigator = new DroneNavigator(air);
        var request = new DroneNavigator.Request(SHIP, origin, origin.offset(14, 0, 0),
                ComponentGrade.CAPITAL, true);
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 1)).path();
        assertTrue(path.stream().anyMatch(cell -> Math.abs(cell.y() - origin.y()) > 80
                || Math.abs(cell.z() - origin.z()) > 80));
        for (int i = 1; i < path.size(); i++) {
            assertEquals(DroneNavigator.Clearance.CLEAR, navigator.sweep(SHIP, path.get(i - 1).centreInModel(),
                    path.get(i).centreInModel(), ComponentGrade.CAPITAL, new TickStamp(2_000 + i)));
        }
    }

    @Test
    void lateHullExtentWidensCoarseSearchBeforeFineFallback() {
        int[] boundsQueries = {0};
        DroneAirspace air = new DroneAirspace() {
            @Override
            public Box read(ShipKey ship, BlockRegion region, TickStamp tick) {
                return box(1, cell -> cell.x() == 6 && Math.abs(cell.y()) <= 80 && Math.abs(cell.z()) <= 80
                        ? Passage.BLOCKED : Passage.OPEN);
            }

            @Override
            public Optional<BlockRegion> bounds(ShipKey ship, TickStamp tick) {
                return ++boundsQueries[0] == 1 ? Optional.empty()
                        : Optional.of(BlockRegion.between(new BlockCell(6, -80, -80), new BlockCell(6, 80, 80)));
            }
        };
        DroneNavigator navigator = new DroneNavigator(air);
        var request = new DroneNavigator.Request(SHIP, ORIGIN, new BlockCell(14, 0, 0),
                ComponentGrade.CAPITAL, true);
        var route = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(navigator, request, 1)).path();
        assertTrue(boundsQueries[0] >= 2);
        assertTrue(route.stream().anyMatch(cell -> Math.abs(cell.y()) > 80 || Math.abs(cell.z()) > 80));
    }

    @Test
    void unknownSnapshotIsRefreshedWithoutRestartingTheRequestOrRequiringRevisionChange() {
        boolean[] ready = {false};
        int[] affectedReads = {0};
        DroneAirspace air = (ship, region, tick) -> {
            boolean affected = region.min().equals(new BlockCell(24, 0, 0));
            if (affected) {
                affectedReads[0]++;
            }
            boolean known = !affected || ready[0];
            return box(1, cell -> known ? DroneAirspace.Passage.OPEN : DroneAirspace.Passage.UNKNOWN);
        };
        DroneNavigator navigator = new DroneNavigator(air);
        var request = dock(new BlockCell(4, 4, 4), new BlockCell(804, 4, 4));
        var first = assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(1)));
        assertEquals(DroneNavigator.WaitReason.AIRSPACE_UNKNOWN, first.reason());
        var before = navigator.diagnostics(request).orElseThrow();
        assertTrue(before.retainedNodes() > 1, "this regression must preserve an already explored graph");
        ready[0] = true;
        var resumed = assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(2)));
        assertEquals(DroneNavigator.WaitReason.BUDGET, resumed.reason(), "readiness awaits scheduling, not a replan");
        var after = navigator.diagnostics(request).orElseThrow();
        assertEquals(before.retainedNodes(), after.retainedNodes());
        assertEquals(before.expanded(), after.expanded());
        assertInstanceOf(DroneNavigator.Plan.Found.class, finish(navigator, request, 3));
        assertTrue(affectedReads[0] >= 2, "the old snapshot must actually be queried again");
    }

    @Test
    void newlyPlacedObstacleInvalidatesAnInProgressSearchBeforeItReturnsAPath() {
        DroneRig.Airspace air = new DroneRig.Airspace();
        DroneNavigator navigator = new DroneNavigator(air);
        var request = dock(new BlockCell(4, 4, 4), new BlockCell(804, 4, 4));
        assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(1)));
        BlockCell obstacle = new BlockCell(20, 4, 4);
        air.block(obstacle);
        var rebuilt = assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(2)));
        assertEquals(DroneNavigator.WaitReason.GEOMETRY_CHANGED, rebuilt.reason());
        assertEquals(1, navigator.diagnostics(request).orElseThrow().retainedNodes(),
                "a changed hull rebuilds the graph");
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 3)).path();
        assertFalse(path.contains(obstacle));
        for (int i = 1; i < path.size(); i++) {
            assertEquals(DroneNavigator.Clearance.CLEAR, navigator.sweep(SHIP, path.get(i - 1).centreInModel(),
                    path.get(i).centreInModel(), ComponentGrade.LIGHT, new TickStamp(3_000 + i)));
        }
    }

    @Test
    void retainedBlockedGeometryCannotProveNoRouteAfterResidencyIsLost() {
        boolean[] resident = {true};
        DroneAirspace air = (ship, region, tick) -> {
            boolean known = resident[0];
            return new DroneAirspace.Box() {
                @Override
                public long revision() {
                    return known ? 1 : -1;
                }

                @Override
                public boolean complete() {
                    return known;
                }

                @Override
                public DroneAirspace.Passage passage(BlockCell cell) {
                    if (!known) {
                        return DroneAirspace.Passage.UNKNOWN;
                    }
                    int extent = Math.max(Math.abs(cell.x()), Math.max(Math.abs(cell.y()), Math.abs(cell.z())));
                    return extent == 6 ? DroneAirspace.Passage.BLOCKED : DroneAirspace.Passage.OPEN;
                }
            };
        };
        DroneNavigator navigator = new DroneNavigator(air);
        var request = dock(ORIGIN, new BlockCell(30, 0, 0));
        assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(1)));
        resident[0] = false;
        for (int tick = 2; tick <= 30; tick++) {
            assertInstanceOf(DroneNavigator.Plan.Pending.class, navigator.plan(request, new TickStamp(tick)));
        }
        resident[0] = true;
        var result = assertInstanceOf(DroneNavigator.Plan.Unreachable.class, finish(navigator, request, 31));
        assertEquals(DroneNavigator.FailureReason.NO_ROUTE, result.reason());
    }

    @Test
    void longRouteRefreshDoesNotSpendEveryQuantumWithoutAdvancing() {
        DroneAirspace open = (ship, region, tick) -> box(1, cell -> DroneAirspace.Passage.OPEN);
        DroneNavigator navigator = new DroneNavigator(open);
        var request = dock(new BlockCell(4, 4, 4), new BlockCell(804, 4, 4));
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 1)).path();
        assertEquals(801, path.size());
        assertEquals(request.target(), path.get(path.size() - 1));
        assertTrue(navigator.diagnostics(request).orElseThrow().regionBoxes() >= 64,
                "crosses the exact-quantum cache-validation starvation threshold");
    }

    @Test
    void sixRequestsAndOverSubscribedServerProgressUnderUnchangedCallerOrder() {
        DroneAirspace open = (ship, region, tick) -> box(1, cell -> DroneAirspace.Passage.OPEN);
        DroneNavigator navigator = new DroneNavigator(open);
        List<DroneNavigator.Request> requests = new ArrayList<>();
        for (int index = 0; index < 64; index++) {
            requests.add(new DroneNavigator.Request(new ShipKey(1 + index / 6),
                    new BlockCell(4, 4 + index * 16, 4), new BlockCell(2_004, 4 + index * 16, 4),
                    ComponentGrade.LIGHT, true).ownedBy(index + 1));
        }
        Set<DroneNavigator.Request> complete = new HashSet<>();
        int maximumRetained = 0;
        for (int tick = 1; tick <= 200 && complete.size() < requests.size(); tick++) {
            for (var request : requests) {
                if (complete.contains(request)) {
                    continue;
                }
                var result = navigator.plan(request, new TickStamp(tick));
                assertFalse(result instanceof DroneNavigator.Plan.Unreachable,
                        "memory pressure must preserve the ongoing graph");
                if (result instanceof DroneNavigator.Plan.Found) {
                    complete.add(request);
                }
                assertTrue(navigator.used(request.ship()) <= DroneNavigator.SHIP_NODES_PER_TICK);
                assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
                assertTrue(navigator.retainedBoxes() <= DroneNavigator.MAX_TOTAL_BOXES);
                maximumRetained = Math.max(maximumRetained, navigator.retainedBoxes());
            }
            if (tick == 10) {
                for (var request : requests) {
                    assertTrue(navigator.diagnostics(request).orElseThrow().expanded() > 0,
                            "every admitted request receives a turn: " + request.ownerToken());
                }
            }
        }
        assertEquals(64, complete.size(), "the full cohort must finish even after snapshot eviction");
        assertEquals(DroneNavigator.MAX_TOTAL_BOXES, maximumRetained, "the test exercises actual memory pressure");
        assertEquals(0, navigator.retainedBoxes());
        assertEquals(0, navigator.retainedNodes());
    }

    @Test
    void cancelIsOwnerScopedAndIdleSearchesReleaseTheirMemory() {
        DroneAirspace unknown = (ship, region, tick) -> box(1, cell -> DroneAirspace.Passage.UNKNOWN);
        DroneNavigator navigator = new DroneNavigator(unknown);
        var a = dock(ORIGIN, new BlockCell(20, 0, 0)).ownedBy(1);
        var b = a.ownedBy(2);
        navigator.plan(a, new TickStamp(1));
        navigator.plan(b, new TickStamp(1));
        assertEquals(2, navigator.searchesInProgress());
        navigator.cancel(a);
        assertEquals(1, navigator.searchesInProgress());
        navigator.sweep(SHIP, ORIGIN.centreInModel(), ORIGIN.centreInModel(), ComponentGrade.LIGHT,
                new TickStamp(102));
        assertEquals(0, navigator.searchesInProgress());
        assertEquals(0, navigator.retainedNodes());
    }

    @Test
    void externalSubcellObstructionAllowsRetreatInsteadOfPoisoningTheStart() {
        DroneAirspace air = new DroneAirspace() {
            @Override
            public Box read(ShipKey ship, BlockRegion region, TickStamp tick) {
                return box(1, cell -> Passage.OPEN);
            }

            @Override
            public Passage externalClearance(ShipKey ship, ModelPoint from, ModelPoint to,
                    DroneAirframeBounds body, TickStamp tick) {
                return DroneCollision.sweep(from, to, body, new BlockCell(2, 4, 4),
                        List.of(BlockCollisionBox.FULL_CELL)) ? Passage.BLOCKED : Passage.OPEN;
            }
        };
        DroneNavigator navigator = new DroneNavigator(air);
        ModelPoint safe = new ModelPoint(1.3, 4.5, 4.5);
        assertEquals(DroneNavigator.Clearance.BLOCKED, navigator.sweep(SHIP, safe,
                new ModelPoint(1.5, 4.5, 4.5), ComponentGrade.LIGHT, new TickStamp(1)));
        assertEquals(DroneNavigator.Clearance.CLEAR, navigator.sweep(SHIP, safe,
                new ModelPoint(.5, 4.5, 4.5), ComponentGrade.LIGHT, new TickStamp(2)));
        BlockCell departure = navigator.departure(SHIP, safe, DroneEnvelope.LIGHT, new TickStamp(3));
        assertEquals(new BlockCell(0, 4, 4), departure);
        assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, dock(departure, new BlockCell(-4, 4, 4)), 4));
    }

    @Test
    void returnPlanReservesTheCellThatTheOutboundRepairWillRestore() {
        DroneAirspace open = (ship, region, tick) -> box(1, cell -> DroneAirspace.Passage.OPEN);
        DroneNavigator navigator = new DroneNavigator(open);
        BlockCell restored = new BlockCell(4, 0, 0);
        var request = dock(ORIGIN, new BlockCell(8, 0, 0)).withBlockedCell(restored);
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 1)).path();
        for (int i = 1; i < path.size(); i++) {
            assertFalse(DroneCollision.sweep(path.get(i - 1).centreInModel(), path.get(i).centreInModel(),
                    DroneAirframeBounds.of(ComponentGrade.LIGHT, false), restored,
                    List.of(BlockCollisionBox.FULL_CELL)));
        }
    }

    @Test
    void sameTickDoorClosureInvalidatesLiveSweepBoxes() {
        long[] generation = {1};
        DroneAirspace air = new DroneAirspace() {
            @Override
            public long revision(ShipKey ship, TickStamp tick) {
                return generation[0];
            }

            @Override
            public Box read(ShipKey ship, BlockRegion region, TickStamp tick) {
                long observed = generation[0];
                return box(observed, cell -> observed > 1 && cell.equals(new BlockCell(2, 4, 4))
                        ? Passage.BLOCKED : Passage.OPEN);
            }
        };
        DroneNavigator navigator = new DroneNavigator(air);
        ModelPoint from = new ModelPoint(.5, 4.5, 4.5), to = new ModelPoint(1.5, 4.5, 4.5);
        TickStamp sameTick = new TickStamp(1);
        assertEquals(DroneNavigator.Clearance.CLEAR,
                navigator.sweep(SHIP, from, to, ComponentGrade.LIGHT, sameTick));
        generation[0]++;
        assertEquals(DroneNavigator.Clearance.BLOCKED,
                navigator.sweep(SHIP, from, to, ComponentGrade.LIGHT, sameTick));
    }

    @Test
    void blockedExternalToolApproachSelectsAnotherWorkFace() {
        DroneAirspace air = new DroneAirspace() {
            @Override
            public Box read(ShipKey ship, BlockRegion region, TickStamp tick) {
                return box(1, cell -> Passage.OPEN);
            }

            @Override
            public Passage externalClearance(ShipKey ship, ModelPoint from, ModelPoint to,
                    DroneAirframeBounds body, TickStamp tick) {
                return DroneCollision.sweep(from, to, body, new BlockCell(1, 0, 0),
                        List.of(new BlockCollisionBox(.1, .4, .4, .2, .6, .6)))
                                ? Passage.BLOCKED : Passage.OPEN;
            }
        };
        DroneNavigator navigator = new DroneNavigator(air);
        var request = new DroneNavigator.Request(SHIP, new BlockCell(5, 0, 0), ORIGIN);
        List<BlockCell> path = assertInstanceOf(DroneNavigator.Plan.Found.class,
                finish(navigator, request, 1)).path();
        BlockCell staging = path.get(path.size() - 1);
        assertFalse(staging.equals(new BlockCell(2, 0, 0)), "the rejected approach must not be retried forever");
        assertEquals(DroneNavigator.Clearance.CLEAR, navigator.sweep(SHIP, staging.centreInModel(),
                DroneNavigator.workStation(ORIGIN, staging, ComponentGrade.LIGHT), ComponentGrade.LIGHT,
                new TickStamp(1_000)));
    }
}
