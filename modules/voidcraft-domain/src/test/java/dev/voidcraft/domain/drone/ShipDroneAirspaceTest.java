package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShipDroneAirspaceTest {
    private static final ShipKey SHIP = new ShipKey(7);
    private static final BlockCell CELL = new BlockCell(2, 2, 2);
    private static final BlockRegion BOX = box(0);

    @Test
    void realOpenDoorAndSlabShapesAreIndependentOfHullExposure() {
        Fixture fixture = new Fixture();
        fixture.shapes.put(CELL, List.of()); // a non-air open door, reported solid by section reads
        BlockCell slab = CELL.offset(1, 0, 0);
        var half = new BlockCollisionBox(0, 0, 0, 1, .5, 1);
        fixture.shapes.put(slab, List.of(half));
        var map = fixture.map();
        var read = map.read(SHIP, BOX, new TickStamp(1));
        assertEquals(DroneAirspace.Passage.OPEN, read.passage(CELL));
        assertEquals(DroneAirspace.Passage.BLOCKED, read.passage(slab));
        assertEquals(List.of(half), read.collisionShape(slab));
        assertEquals(fixture.extent, map.bounds(SHIP, new TickStamp(1)).orElseThrow());
        assertEquals(1, fixture.sectionReads);
    }

    @Test
    void unloadedMapRemainsUnknownAndBecomesKnownOnLaterTick() {
        Fixture fixture = new Fixture();
        fixture.unloaded.add(BlockSection.sectionMinOf(CELL));
        var map = fixture.map();
        assertEquals(DroneAirspace.Passage.UNKNOWN, map.read(SHIP, BOX, new TickStamp(1)).passage(CELL));
        fixture.unloaded.clear();
        assertEquals(DroneAirspace.Passage.OPEN, map.read(SHIP, BOX, new TickStamp(2)).passage(CELL));
        fixture.unloaded.add(BlockSection.sectionMinOf(CELL));
        assertEquals(DroneAirspace.Passage.UNKNOWN, map.read(SHIP, BOX, new TickStamp(3)).passage(CELL),
                "a previously clear cached box does not grant passage through unloaded geometry");
        fixture.shapes.put(CELL, List.of(BlockCollisionBox.FULL_CELL));
        fixture.unloaded.clear();
        assertEquals(DroneAirspace.Passage.BLOCKED, map.read(SHIP, BOX, new TickStamp(4)).passage(CELL));
    }

    @Test
    void distantEditsPreserveLocalRevisionButNearbyDoorChangeInvalidatesIt() {
        Fixture fixture = new Fixture();
        fixture.shapes.put(CELL, List.of());
        var map = fixture.map();
        var first = map.read(SHIP, BOX, new TickStamp(1));
        fixture.change(map, new BlockCell(100, 2, 2), 2);
        var distant = map.read(SHIP, BOX, new TickStamp(2));
        assertEquals(first.revision(), distant.revision());
        fixture.shapes.put(CELL, List.of(BlockCollisionBox.FULL_CELL));
        fixture.change(map, CELL, 3);
        var changed = map.read(SHIP, BOX, new TickStamp(3));
        assertNotEquals(first.revision(), changed.revision());
        assertEquals(DroneAirspace.Passage.BLOCKED, changed.passage(CELL));
        assertEquals(DroneAirspace.Passage.OPEN, first.passage(CELL), "published snapshots are immutable");
    }

    @Test
    void neighbourDependentShapeInvalidationCrossesBoxBoundary() {
        Fixture fixture = new Fixture();
        BlockCell fence = new BlockCell(7, 2, 2);
        fixture.shapes.put(fence, List.of());
        var map = fixture.map();
        map.read(SHIP, BOX, new TickStamp(1));
        fixture.shapes.put(fence, List.of(new BlockCollisionBox(.4, 0, .4, .6, 1.5, .6)));
        fixture.change(map, new BlockCell(8, 2, 2), 2);
        assertEquals(DroneAirspace.Passage.BLOCKED, map.read(SHIP, BOX, new TickStamp(2)).passage(fence));
    }

    @Test
    void projectedDoorCollisionChangeInvalidatesWarmedFlightReadsInTheSameTick() {
        Fixture fixture = new Fixture();
        fixture.shapes.put(CELL, List.of());
        var map = fixture.map();
        var navigator = new DroneNavigator(map);
        TickStamp now = new TickStamp(1);
        assertEquals(DroneNavigator.Clearance.CLEAR,
                navigator.localSweep(SHIP, CELL.centreInModel(), CELL.centreInModel(),
                        DroneEnvelope.LIGHT, now));
        long before = map.revision(SHIP, now);
        fixture.shapes.put(CELL, List.of(BlockCollisionBox.FULL_CELL));
        map.collisionChanged(fixture.resolve(SHIP).orElseThrow(), CELL);
        assertNotEquals(before, map.revision(SHIP, now));
        assertEquals(DroneNavigator.Clearance.BLOCKED,
                navigator.localSweep(SHIP, CELL.centreInModel(), CELL.centreInModel(),
                        DroneEnvelope.LIGHT, now), "same block ID with a closed shape must stop current flight");
    }

    @Test
    void changingShipEpochNeverReusesOldCollisionGeometry() {
        Fixture fixture = new Fixture();
        var map = fixture.map();
        var first = map.read(SHIP, BOX, new TickStamp(1));
        fixture.epoch = 2;
        fixture.shapes.put(CELL, List.of(BlockCollisionBox.FULL_CELL));
        var next = map.read(SHIP, BOX, new TickStamp(2));
        assertNotEquals(first.revision(), next.revision());
        assertEquals(DroneAirspace.Passage.BLOCKED, next.passage(CELL));
    }

    @Test
    void fullHullExtentSurvivesBudgetTicksUntilAnEditOrResidencyChange() {
        Fixture fixture = new Fixture();
        var map = fixture.map();
        assertEquals(fixture.extent, map.bounds(SHIP, new TickStamp(1)).orElseThrow());
        assertEquals(fixture.extent, map.bounds(SHIP, new TickStamp(2)).orElseThrow());
        assertEquals(1, fixture.extentReads, "unchanged model bounds do not need a new world read each tick");
        fixture.extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(255, 31, 31));
        fixture.change(map, new BlockCell(200, 0, 0), 3);
        assertEquals(fixture.extent, map.bounds(SHIP, new TickStamp(3)).orElseThrow());
        assertEquals(2, fixture.extentReads);
        fixture.unloaded.add(BlockSection.sectionMinOf(CELL));
        assertFalse(map.read(SHIP, BOX, new TickStamp(4)).complete());
        fixture.unloaded.clear();
        assertEquals(fixture.extent, map.bounds(SHIP, new TickStamp(5)).orElseThrow());
        assertEquals(3, fixture.extentReads);
    }

    @Test
    void denseBoxesProgressAcrossTicksWithinShipAndServerBudgets() {
        Fixture fixture = new Fixture();
        fixture.filled = true;
        var map = fixture.map();
        for (long ship = 7; ship < 16; ship++) {
            ShipKey key = new ShipKey(ship);
            for (int offset = 0; offset < 64; offset += 8) {
                map.read(key, box(offset), new TickStamp(1));
            }
            assertTrue(map.used(key) <= ShipDroneAirspace.SHIP_READS_PER_TICK);
        }
        assertTrue(map.serverUsed() <= ShipDroneAirspace.SERVER_READS_PER_TICK);
        var answer = map.read(SHIP, box(8), new TickStamp(2));
        for (int x = 8; x < 16; x++) {
            for (int y = 0; y < 8; y++) {
                for (int z = 0; z < 8; z++) {
                    assertEquals(DroneAirspace.Passage.BLOCKED, answer.passage(new BlockCell(x, y, z)));
                }
            }
        }
    }

    @Test
    void rebuildingAnEvictedUnchangedBoxPreservesItsGeometryIdentity() {
        Fixture fixture = new Fixture();
        fixture.shapes.put(CELL, List.of(BlockCollisionBox.FULL_CELL));
        var map = fixture.map();
        var first = map.read(SHIP, BOX, new TickStamp(1));
        assertTrue(first.complete());
        long generation = map.revision(SHIP, new TickStamp(1));
        for (int i = 0; i <= ShipDroneAirspace.MAX_BOXES; i++) {
            map.read(SHIP, box(512 + i * 8), new TickStamp(i + 2));
        }
        var rebuilt = map.read(SHIP, BOX, new TickStamp(1_000));
        assertTrue(rebuilt.complete());
        assertEquals(first.revision(), rebuilt.revision(), "LRU eviction is not a structural edit");
        assertEquals(generation, map.revision(SHIP, new TickStamp(1_000)),
                "cache churn must not invalidate incremental verification of an unchanged hull");
        fixture.unloaded.add(BlockSection.sectionMinOf(CELL));
        assertFalse(map.read(SHIP, BOX, new TickStamp(1_001)).complete());
    }

    @Test
    void actualBoundedGeometryFindsCapitalDetourBeforeMissionWaitExpires() {
        Fixture fixture = new Fixture();
        fixture.extent = BlockRegion.between(new BlockCell(6, -80, -80), new BlockCell(6, 80, 80));
        fixture.filled = true;
        var map = fixture.map();
        var navigator = new DroneNavigator(map);
        var request = new DroneNavigator.Request(SHIP, new BlockCell(0, 0, 0), new BlockCell(14, 0, 0),
                ComponentGrade.CAPITAL, true);
        for (int tick = 1; tick <= 300; tick++) {
            var result = navigator.plan(request, new TickStamp(tick));
            assertTrue(map.used(SHIP) <= ShipDroneAirspace.SHIP_READS_PER_TICK);
            assertTrue(map.serverUsed() <= ShipDroneAirspace.SERVER_READS_PER_TICK);
            assertTrue(navigator.used(SHIP) <= DroneNavigator.SHIP_NODES_PER_TICK);
            assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
            if (result instanceof DroneNavigator.Plan.Found found) {
                assertTrue(found.path().stream().anyMatch(cell -> Math.abs(cell.y()) > 80 || Math.abs(cell.z()) > 80));
                return;
            }
            assertTrue(result instanceof DroneNavigator.Plan.Pending,
                    "finite loaded wall has reachable air around its complete extent");
        }
        throw new AssertionError("loaded stationary hull must not restart forever after geometry cache eviction: "
                + navigator.diagnostics(request));
    }

    @Test
    void fixedOrderCarriersShareActualGeometryBudgetsWithoutLosingTheirSearches() {
        Fixture fixture = new Fixture();
        fixture.extent = BlockRegion.between(new BlockCell(6, -80, -80), new BlockCell(6, 80, 80));
        fixture.filled = true;
        var map = fixture.map();
        var navigator = new DroneNavigator(map);
        List<DroneNavigator.Request> requests = new ArrayList<>();
        Set<DroneNavigator.Request> complete = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            requests.add(new DroneNavigator.Request(new ShipKey(SHIP.value() + i), new BlockCell(0, 0, 0),
                    new BlockCell(14, 0, 0), ComponentGrade.CAPITAL, true));
        }
        for (int tick = 1; tick <= 600; tick++) {
            for (var request : requests) {
                if (complete.contains(request)) {
                    continue;
                }
                var result = navigator.plan(request, new TickStamp(tick));
                assertTrue(map.used(request.ship()) <= ShipDroneAirspace.SHIP_READS_PER_TICK);
                assertTrue(map.serverUsed() <= ShipDroneAirspace.SERVER_READS_PER_TICK);
                assertTrue(navigator.used(request.ship()) <= DroneNavigator.SHIP_NODES_PER_TICK);
                assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
                assertTrue(navigator.retainedBoxes() <= DroneNavigator.MAX_TOTAL_BOXES);
                assertFalse(result instanceof DroneNavigator.Plan.Unreachable,
                        () -> "loaded finite search failed under concurrent geometry reads: " + result
                                + "; " + navigator.diagnostics(request));
                if (result instanceof DroneNavigator.Plan.Found) {
                    complete.add(request);
                }
            }
            if (complete.size() == requests.size()) {
                return;
            }
        }
        throw new AssertionError("all fixed-order carriers must finish before the mission wait expires: "
                + complete.size() + "/" + requests.size());
    }

    private static BlockRegion box(int x) {
        return BlockRegion.between(new BlockCell(x, 0, 0), new BlockCell(x + 7, 7, 7));
    }

    private static final class Fixture implements ShipDirectory, ShipBlockPort {
        private static final BlockTypeId SOLID = new BlockTypeId("minecraft", "stone");
        private final Map<BlockCell, List<BlockCollisionBox>> shapes = new HashMap<>();
        private final Set<BlockCell> unloaded = new HashSet<>();
        private BlockRegion extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(127, 31, 31));
        private long epoch = 1;
        private int sectionReads;
        private int extentReads;
        private boolean filled;

        ShipDroneAirspace map() {
            return new ShipDroneAirspace(this, this, (ship, from, to, body, now) -> DroneAirspace.Passage.OPEN);
        }

        void change(ShipDroneAirspace map, BlockCell cell, long tick) {
            map.onStructureChanged(new ShipStructureChange(resolve(SHIP).orElseThrow(), BlockRegion.of(cell),
                    StructureChangeKind.BLOCKS_REPLACED, new TickStamp(tick), Optional.empty()));
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return ShipResult.of(new ShipHandle(key, new ShipEpoch(epoch)));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            throw new UnsupportedOperationException("not a lifecycle fixture");
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(resolve(SHIP).orElseThrow());
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            extentReads++;
            return ShipResult.of(extent);
        }

        @Override
        public long maxSampleRegionCells() {
            return 512;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            return unloaded.contains(BlockSection.sectionMinOf(cell))
                    ? ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT) : ShipResult.of(BlockSample.empty(cell));
        }

        @Override
        public boolean supportsSectionReads() {
            return true;
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle ship, int sx, int sy, int sz) {
            sectionReads++;
            BlockCell origin = new BlockCell(sx * 16, sy * 16, sz * 16);
            short[] cells = new short[BlockSection.CELLS];
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        if (filled || shapes.containsKey(origin.offset(x, y, z))) {
                            cells[BlockSection.index(x, y, z)] = 1;
                        }
                    }
                }
            }
            return ShipResult.of(BlockSection.of(origin, List.of(BlockSection.Entry.AIR,
                    new BlockSection.Entry(SOLID, true, Optional.empty())), cells));
        }

        @Override
        public ShipResult<List<BlockCollisionBox>> collisionShape(ShipHandle ship, BlockCell cell) {
            return ShipResult.of(shapes.getOrDefault(cell, filled ? List.of(BlockCollisionBox.FULL_CELL) : List.of()));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("navigation must use bounded section reads");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("read-only navigation fixture");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            return commit(plan);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            throw new UnsupportedOperationException("test drives exact authored changes explicitly");
        }
    }
}
