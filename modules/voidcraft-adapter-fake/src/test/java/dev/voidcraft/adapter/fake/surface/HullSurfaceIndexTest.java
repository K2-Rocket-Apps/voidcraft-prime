package dev.voidcraft.adapter.fake.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.domain.surface.SurfaceBounds;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.domain.surface.SurfaceFreshness;
import dev.voidcraft.domain.surface.SurfaceQuery;
import dev.voidcraft.domain.surface.SurfaceStatus;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link HullSurfaceIndex} (Issue #661) against an independently coded flood-fill oracle over the whole padded hull:
 * hollow, multi-section and randomly generated hulls with enclosed rooms; incremental updates after a removal with no
 * rescan; refusal of unread and non-resident sections as {@code UNKNOWN}; its budgets; and the damage path.
 */
class HullSurfaceIndexTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plating");

    private final FakeShipWorld world = new FakeShipWorld();
    private final CountingPort port;
    private final HullSurfaceIndex index;
    private long tick = 10L;

    HullSurfaceIndexTest() {
        world.sectionReads(true);
        port = new CountingPort(world.blocks());
        index = new HullSurfaceIndex(world.directory(), port);
        world.blocks().addStructureListener(index);
    }

    @Test
    void crushViewUsesOnlyResidentLocalCellsOfALargeSparseHull() {
        BlockCell nose = new BlockCell(0, 0, 0);
        BlockCell torch = new BlockCell(1, 0, 0);
        BlockCell gap = new BlockCell(0, 1, 0);
        BlockCell far = new BlockCell(110, 110, 110);
        ShipKey ship = add(Map.of(nose, PLATE, torch, new BlockTypeId("minecraft", "torch"), far, PLATE));
        build(ship);
        ShipHandle handle = world.handleOf(ship);
        long sections = port.reads;
        int[] samples = {0};
        var material = new CollisionMaterialPort() {
            @Override
            public ShipResult<Sample> hullMaterial(ShipHandle target, BlockCell cell) {
                samples[0]++;
                return world.blocks().sample(target, cell).map(block -> block.type().equals(PLATE)
                        ? new Sample(PLATE, true, 2, 6) : Sample.EMPTY);
            }

            @Override
            public ShipResult<Sample> terrainMaterial(DimensionKey level, BlockCell cell) {
                throw new AssertionError("the planner must only read the target ship");
            }
        };
        var view = ContactCrushView.resident(world.directory(), index, material,
                new ComponentRegistry(new ComponentTypeCatalog()), (target, cell) -> !cell.equals(far));
        var revision = view.revision(handle).orElseThrow();
        assertEquals(SurfaceCellState.EXTERIOR, view.sample(handle, revision, nose, now()).orElseThrow().surface());
        assertEquals(SurfaceCellState.EMPTY, view.sample(handle, revision, gap, now()).orElseThrow().surface());
        assertFalse(view.sample(handle, revision, torch, now()).orElseThrow().material().contact());
        assertEquals(sections, port.reads);
        assertEquals(3, samples[0]);
        assertEquals(PLATE, world.blocks().sample(handle, nose).orElseThrow().type());

        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(nose));
        assertFalse(view.sample(handle, revision, nose, now()).isAvailable());
        assertEquals(3, samples[0]);
        assertEquals(revision.structure() + 1, view.revision(handle).orElseThrow().structure());
    }

    @Test
    @DisplayName("a hollow box spanning sections: its skin is exterior, its inner fitting interior, its room empty")
    void hollowBox() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(-5, -3, -7, 30, 20, 40);
        BlockCell fitting = new BlockCell(10, 10, 10);
        blocks.put(fitting, PLATE);
        ShipKey ship = add(blocks);
        build(ship);
        BlockRegion all = BlockRegion.between(new BlockCell(-6, -4, -8), new BlockCell(31, 21, 41));
        assertMatchesOracle(blocks, ship, all);
        SurfaceQuery near = query(ship, BlockRegion.between(new BlockCell(8, 8, 8), new BlockCell(12, 12, 12)));
        assertEquals(SurfaceCellState.INTERIOR, near.state(fitting));
        assertEquals(SurfaceCellState.EMPTY, near.state(new BlockCell(9, 10, 10)));
        assertEquals(SurfaceFreshness.CURRENT, near.freshness());
    }

    @Test
    @DisplayName("random hulls with rooms, pockets and holes across section faces agree with the oracle cell for cell")
    void randomHullsAgreeWithTheOracle() {
        Random random = new Random(661);
        for (int round = 0; round < 12; round++) {
            Map<BlockCell, BlockTypeId> blocks = randomHull(random);
            ShipKey ship = add(blocks);
            build(ship);
            BlockRegion extent = extentOf(blocks);
            Map<BlockCell, SurfaceCellState> oracle = oracle(blocks);
            for (int probe = 0; probe < 6; probe++) {
                BlockCell corner = new BlockCell(
                        extent.min().x() - 2 + random.nextInt(extent.max().x() - extent.min().x() + 4),
                        extent.min().y() - 2 + random.nextInt(extent.max().y() - extent.min().y() + 4),
                        extent.min().z() - 2 + random.nextInt(extent.max().z() - extent.min().z() + 4));
                BlockRegion box = BlockRegion.between(corner, corner.offset(15, 15, 15));
                SurfaceQuery answer = query(ship, box);
                assertEquals(SurfaceFreshness.CURRENT, answer.freshness(), "round " + round);
                for (BlockCell cell : cellsOf(box)) {
                    assertEquals(oracle.getOrDefault(cell, SurfaceCellState.EMPTY), answer.state(cell),
                            "round " + round + " cell " + cell);
                }
            }
        }
    }

    @Test
    @DisplayName("a crushed exterior cell exposes the cell behind it by the next query, re-reading one section only")
    void removalIsIncremental() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 47, 31, 63);
        BlockCell behind = new BlockCell(1, 15, 30);
        blocks.put(behind, PLATE);
        ShipKey ship = add(blocks);
        build(ship);
        BlockRegion box = BlockRegion.between(new BlockCell(0, 8, 24), new BlockCell(15, 23, 39));
        assertEquals(SurfaceCellState.INTERIOR, query(ship, box).state(behind));
        long reads = port.reads;
        long rebuilds = index.status(ship).orElseThrow().rebuilds();
        long reopens = index.status(ship).orElseThrow().reopens();
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(new BlockCell(0, 15, 30)));
        SurfaceQuery stale = query(ship, box);
        assertEquals(SurfaceFreshness.STALE, stale.freshness(), "a change not yet read is labelled");
        index.tick(now());
        SurfaceQuery after = query(ship, box);
        assertEquals(SurfaceFreshness.CURRENT, after.freshness());
        assertEquals(SurfaceCellState.EMPTY, after.state(new BlockCell(0, 15, 30)));
        assertEquals(SurfaceCellState.EXTERIOR, after.state(behind), "the room is open to space now");
        assertEquals(SurfaceCellState.EXTERIOR, query(ship, BlockRegion.between(new BlockCell(32, 8, 24),
                new BlockCell(47, 23, 39))).state(new BlockCell(47, 15, 30)), "the far wall's outside still is");
        assertEquals(1, port.reads - reads, "one section read again, not the hull");
        assertEquals(rebuilds, index.status(ship).orElseThrow().rebuilds(), "a removal needs no rebuild");
        assertEquals(reopens + 1, index.status(ship).orElseThrow().reopens(), "it grows the air graph in place");
        assertMatchesOracle(world.placedBlocks(ship), ship, BlockRegion.between(new BlockCell(-1, -1, -1),
                new BlockCell(30, 30, 30)));
    }

    @Test
    @DisplayName("random removals and placements, one a tick, keep every cell equal to the oracle")
    void randomEditsStayExact() {
        Random random = new Random(6610);
        Map<BlockCell, BlockTypeId> blocks = randomHull(random);
        ShipKey ship = add(blocks);
        build(ship);
        BlockRegion extent = extentOf(blocks);
        for (int step = 0; step < 60; step++) {
            Map<BlockCell, BlockTypeId> now = world.placedBlocks(ship);
            List<BlockCell> cells = new java.util.ArrayList<>(now.keySet());
            cells.sort(java.util.Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z));
            if (step % 3 == 2) {
                BlockCell at = new BlockCell(
                        extent.min().x() + random.nextInt(extent.max().x() - extent.min().x() + 1),
                        extent.min().y() + random.nextInt(extent.max().y() - extent.min().y() + 1),
                        extent.min().z() + random.nextInt(extent.max().z() - extent.min().z() + 1));
                world.authorBlockChange(ship, new BlockMutation.SetBlock(at, PLATE));
            } else {
                world.authorBlockChange(ship, new BlockMutation.RemoveBlock(cells.get(random.nextInt(cells.size()))));
            }
            index.demand(ship, now());
            index.tick(now());
            if (step % 6 == 5) {
                assertMatchesOracle(world.placedBlocks(ship), ship, BlockRegion.between(extent.min().offset(-1, -1, -1),
                        extent.max().offset(1, 1, 1)));
            }
        }
        SurfaceStatus status = index.status(ship).orElseThrow();
        assertTrue(status.reopens() > 0 && status.rebuilds() > 0, "both paths ran: " + status);
    }

    @Test
    @DisplayName("a damage plan, committed without a structure event, still reaches the index")
    void damageCommitsAreRead() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 20, 20, 20);
        BlockCell behind = new BlockCell(1, 10, 10);
        blocks.put(behind, PLATE);
        ShipKey ship = add(blocks);
        build(ship);
        BlockCell hole = new BlockCell(0, 10, 10);
        ShipHandle handle = world.handleOf(ship);
        BlockMutationPlan plan = new BlockMutationPlan(handle, new PlanId(4_242),
                List.of(new BlockMutation.RemoveBlock(hole)));
        ShipResult<CommittedPlan> committed = world.blocks().commitWithoutStructureNotification(plan);
        assertTrue(committed.isAvailable(), committed.toString());
        index.onDamageCommitted(new DamagePlan(DamagePlan.SCHEMA_VERSION, handle, 7L, 7L, DamageKind.BLAST,
                "collision:test", plan.mutations(), List.of(), List.of(), List.of(),
                EnergyAccount.afterShield(1, 0, 0), new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(hole), List.of(), false), now());
        BlockRegion box = BlockRegion.between(new BlockCell(0, 5, 5), new BlockCell(5, 15, 15));
        assertEquals(SurfaceFreshness.STALE, query(ship, box).freshness());
        index.tick(now());
        SurfaceQuery after = query(ship, box);
        assertEquals(SurfaceFreshness.CURRENT, after.freshness());
        assertEquals(SurfaceCellState.EXTERIOR, after.state(behind));
    }

    @Test
    @DisplayName("sections not read, or not resident, answer UNKNOWN, never air")
    void unknownIsNeverAir() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 63, 15, 15);
        ShipKey ship = add(blocks);
        BlockRegion box = BlockRegion.between(new BlockCell(40, 0, 0), new BlockCell(55, 15, 15));
        SurfaceQuery unheld = query(ship, box);
        assertEquals(SurfaceFreshness.UNKNOWN, unheld.freshness(), "a hull nobody demanded is unknown");
        assertEquals(box.cellCount(), unheld.count(SurfaceCellState.UNKNOWN));
        port.refuse(new int[] {3, 0, 0});
        build(ship, 30);
        SurfaceQuery partial = query(ship, box);
        assertEquals(SurfaceFreshness.PARTIAL, partial.freshness());
        assertEquals(SurfaceCellState.UNKNOWN, partial.state(new BlockCell(50, 0, 0)), "not resident: unknown");
        assertEquals(SurfaceCellState.UNKNOWN, partial.state(new BlockCell(50, 5, 5)), "its air too");
        assertEquals(SurfaceCellState.EXTERIOR, partial.state(new BlockCell(40, 0, 0)));
        assertEquals(1, index.status(ship).orElseThrow().absentSections());
        port.refuse(null);
        build(ship, HullSurfaceIndex.RETRY_TICKS + 2);
        assertEquals(SurfaceFreshness.CURRENT, query(ship, box).freshness(), "read once resident again");
        assertMatchesOracle(blocks, ship, box);
    }

    @Test
    @DisplayName("an exterior cell is proven before the whole hull is read; an enclosed one only once it is closed")
    void provenOutsideBeforeComplete() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 255, 31, 31);
        BlockCell fitting = new BlockCell(250, 10, 10);
        blocks.put(fitting, PLATE);
        ShipKey ship = add(blocks);
        BlockRegion bow = BlockRegion.between(new BlockCell(240, 8, 8), new BlockCell(255, 23, 23));
        index.demand(ship, bow, now());
        index.tick(now());
        SurfaceQuery first = query(ship, bow);
        SurfaceStatus status = index.status(ship).orElseThrow();
        assertTrue(status.readSections() < status.boxSections(), "not everything is read yet");
        assertEquals(SurfaceCellState.EXTERIOR, first.state(new BlockCell(255, 10, 10)), "her bow plate is proven");
        assertEquals(SurfaceCellState.EMPTY, first.state(new BlockCell(249, 10, 10)));
        assertEquals(SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN, first.state(fitting),
                "her hold still reaches sections not read: not yet proven enclosed");
        assertEquals(SurfaceFreshness.PARTIAL, first.freshness());
        build(ship);
        SurfaceQuery whole = query(ship, bow);
        assertEquals(SurfaceCellState.INTERIOR, whole.state(fitting));
        assertEquals(SurfaceFreshness.CURRENT, whole.freshness());
    }

    @Test
    @DisplayName("never more than its section budget a tick, and a settled hull costs no reads")
    void budget() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 120, 60, 150);
        ShipKey ship = add(blocks);
        ShipKey other = add(hollowBox(0, 0, 0, 100, 40, 100));
        for (int i = 0; i < 400; i++) {
            long reads = port.reads;
            index.demand(ship, now());
            index.demand(other, now());
            index.tick(now());
            assertTrue(port.reads - reads <= HullSurfaceIndex.SECTIONS_PER_TICK, "first reads within budget");
        }
        assertEquals(0, index.status(ship).orElseThrow().unreadSections(), "the first hull is read through");
        assertEquals(0, index.status(other).orElseThrow().unreadSections(), "and the second");
        long settled = port.reads;
        for (int i = 0; i < 100; i++) {
            index.demand(ship, now());
            index.demand(other, now());
            index.tick(now());
        }
        assertEquals(settled, port.reads, "an unchanged hull is not read again");
    }

    @Test
    @DisplayName("a box over the bound is refused; a forgotten hull is unknown; a newcomer evicts the oldest")
    void boundsAndForgetting() {
        ShipKey ship = add(hollowBox(0, 0, 0, 40, 40, 40));
        build(ship);
        ShipResult<SurfaceQuery> big = index.query(ship,
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(40, 40, 40)), now());
        assertFalse(big.isAvailable());
        assertEquals(FaultCode.REQUEST_TOO_LARGE, big.fault().orElseThrow().code());
        tick += HullSurfaceIndex.FORGET_TICKS + 1;
        index.tick(now());
        assertEquals(0, index.held());
        assertEquals(SurfaceFreshness.UNKNOWN,
                query(ship, BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(3, 3, 3))).freshness());
    }

    @Test
    @DisplayName("coarse bounds: a tight box round the hull and one per section, so a thin boom is not a whole box")
    void coarseBounds() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 15, 15, 15);
        for (int x = 16; x < 80; x++) {
            blocks.put(new BlockCell(x, 2, 3), PLATE);
        }
        blocks.put(new BlockCell(79, 40, 3), PLATE);
        ShipKey ship = add(blocks);
        build(ship);
        SurfaceBounds bounds = index.bounds(ship).orElseThrow();
        assertEquals(SurfaceFreshness.CURRENT, bounds.freshness());
        assertEquals(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(79, 40, 15)),
                bounds.occupied().orElseThrow());
        assertEquals(6, bounds.sections().size(), "the box, four boom sections and the tip's own");
        assertTrue(bounds.sections().contains(BlockRegion.between(new BlockCell(16, 2, 3),
                new BlockCell(31, 2, 3))), "a boom section's box is the boom: " + bounds.sections());
        long occupiedCells = bounds.sections().stream().mapToLong(BlockRegion::cellCount).sum();
        assertTrue(occupiedCells < bounds.occupied().orElseThrow().cellCount() / 10);
    }

    @Test
    @DisplayName("a reassembled ship (new incarnation) is read afresh, not answered from the old one")
    void anotherIncarnationIsUnknownUntilRead() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 20, 20, 20);
        ShipKey ship = add(blocks);
        build(ship);
        world.retire(ship);
        SurfaceQuery gone = query(ship, BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(3, 3, 3)));
        assertEquals(SurfaceFreshness.UNKNOWN, gone.freshness());
    }

    @Test
    @DisplayName("past the tick's rebuilds a hull answers STALE, exposure unknown, and is exact the tick after")
    void rebuildsAreBudgeted() {
        int count = HullSurfaceIndex.REBUILDS_PER_TICK + 2;
        List<ShipKey> ships = new java.util.ArrayList<>();
        List<Map<BlockCell, BlockTypeId>> hulls = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 20, 20, 20);
            hulls.add(blocks);
            ships.add(add(blocks));
        }
        for (int t = 0; t < 200; t++) {
            for (ShipKey ship : ships) {
                index.demand(ship, now());
            }
            index.tick(now());
        }
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 15, 15));
        for (ShipKey ship : ships) {
            assertEquals(SurfaceFreshness.CURRENT, query(ship, box).freshness());
            // A placement can split air: each needs a rebuild.
            world.authorBlockChange(ship, new BlockMutation.SetBlock(new BlockCell(5, 5, 5), PLATE));
        }
        long deferred = index.deferredRebuilds();
        index.tick(now());
        assertEquals(deferred + 2, index.deferredRebuilds(), "two hulls wait for the next tick");
        int stale = 0;
        for (ShipKey ship : ships) {
            SurfaceQuery answer = query(ship, box);
            if (answer.freshness() == SurfaceFreshness.STALE) {
                stale++;
                assertEquals(SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN, answer.state(new BlockCell(5, 5, 5)),
                        "occupancy known, exposure not");
            }
        }
        assertEquals(2, stale);
        index.tick(now());
        for (int i = 0; i < count; i++) {
            assertEquals(SurfaceFreshness.CURRENT, query(ships.get(i), box).freshness());
            assertMatchesOracle(world.placedBlocks(ships.get(i)), ships.get(i), box);
        }
    }

    @Test
    @DisplayName("a hull whose ship comes back as another incarnation is read afresh; its old bounds are hidden")
    void sameKeyReincarnationIsReadAfresh() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 40, 20, 20);
        ShipKey ship = add(blocks);
        build(ship);
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 15, 15));
        assertEquals(SurfaceFreshness.CURRENT, query(ship, box).freshness());
        long reads = port.reads;
        world.suspend(ship);
        world.reload(ship);
        assertEquals(SurfaceFreshness.UNKNOWN, query(ship, box).freshness(), "the old incarnation is not answered");
        assertTrue(index.bounds(ship).isEmpty(), "nor are its bounds");
        build(ship);
        assertTrue(port.reads > reads, "read afresh");
        assertEquals(SurfaceFreshness.CURRENT, query(ship, box).freshness());
        assertEquals(SurfaceFreshness.CURRENT, index.bounds(ship).orElseThrow().freshness());
        assertMatchesOracle(blocks, ship, box);
    }

    // -----------------------------------------------------------------

    private void assertMatchesOracle(Map<BlockCell, BlockTypeId> blocks, ShipKey ship, BlockRegion region) {
        Map<BlockCell, SurfaceCellState> oracle = oracle(blocks);
        for (int x = region.min().x(); x <= region.max().x(); x += 16) {
            for (int y = region.min().y(); y <= region.max().y(); y += 16) {
                for (int z = region.min().z(); z <= region.max().z(); z += 16) {
                    BlockRegion box = BlockRegion.between(new BlockCell(x, y, z), new BlockCell(
                            Math.min(region.max().x(), x + 15), Math.min(region.max().y(), y + 15),
                            Math.min(region.max().z(), z + 15)));
                    SurfaceQuery answer = query(ship, box);
                    for (BlockCell cell : cellsOf(box)) {
                        assertEquals(oracle.getOrDefault(cell, SurfaceCellState.EMPTY), answer.state(cell),
                                cell.toString());
                    }
                }
            }
        }
    }

    private SurfaceQuery query(ShipKey ship, BlockRegion box) {
        return index.query(ship, box, new TickStamp(tick)).orElseThrow();
    }

    private void build(ShipKey ship) {
        build(ship, 2_000);
        SurfaceStatus status = index.status(ship).orElseThrow();
        assertEquals(status.boxSections(), status.readSections(), "every section read");
    }

    private void build(ShipKey ship, int ticks) {
        for (int i = 0; i < ticks; i++) {
            index.demand(ship, now());
            index.tick(now());
            SurfaceStatus status = index.status(ship).orElse(null);
            if (status != null && status.boxSections() > 0 && status.readSections() == status.boxSections()
                    && status.dirtySections() == 0) {
                return;
            }
        }
    }

    private ShipKey add(Map<BlockCell, BlockTypeId> blocks) {
        return world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN, new WorldPoint(0, 64, 0),
                Rotation.IDENTITY, 1.0), new MassProperties(10_000.0, new ModelPoint(4, 3, 6)), blocks);
    }

    private TickStamp now() {
        return new TickStamp(tick++);
    }

    private static List<BlockCell> cellsOf(BlockRegion box) {
        List<BlockCell> cells = new java.util.ArrayList<>();
        for (int x = box.min().x(); x <= box.max().x(); x++) {
            for (int y = box.min().y(); y <= box.max().y(); y++) {
                for (int z = box.min().z(); z <= box.max().z(); z++) {
                    cells.add(new BlockCell(x, y, z));
                }
            }
        }
        return cells;
    }

    private static Map<BlockCell, BlockTypeId> hollowBox(int x0, int y0, int z0, int x1, int y1, int z1) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        return blocks;
    }

    /** Hollow rooms, solid blobs, a one-cell checkerboard pocket, and random holes, across section faces. */
    private static Map<BlockCell, BlockTypeId> randomHull(Random random) {
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        int ox = random.nextInt(40) - 20;
        int oy = random.nextInt(40) - 20;
        int oz = random.nextInt(40) - 20;
        for (int room = 0; room < 5; room++) {
            int x0 = ox + random.nextInt(30);
            int y0 = oy + random.nextInt(20);
            int z0 = oz + random.nextInt(30);
            blocks.putAll(hollowBox(x0, y0, z0, x0 + 4 + random.nextInt(24), y0 + 4 + random.nextInt(16),
                    z0 + 4 + random.nextInt(24)));
        }
        for (int blob = 0; blob < 4; blob++) {
            int x0 = ox + random.nextInt(40);
            int y0 = oy + random.nextInt(25);
            int z0 = oz + random.nextInt(40);
            for (int x = x0; x < x0 + 1 + random.nextInt(6); x++) {
                for (int y = y0; y < y0 + 1 + random.nextInt(6); y++) {
                    for (int z = z0; z < z0 + 1 + random.nextInt(6); z++) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        int cx = ox + 10;
        int cy = oy + 10;
        int cz = oz + 10;
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                for (int z = 0; z < 8; z++) {
                    if ((x + y + z) % 2 == 0) {
                        blocks.put(new BlockCell(cx + x, cy + y, cz + z), PLATE);
                    }
                }
            }
        }
        List<BlockCell> cells = new java.util.ArrayList<>(blocks.keySet());
        cells.sort(java.util.Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z));
        for (int hole = 0; hole < 12; hole++) {
            blocks.remove(cells.get(random.nextInt(cells.size())));
        }
        return blocks;
    }

    private static BlockRegion extentOf(Map<BlockCell, ?> blocks) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : blocks.keySet()) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /** An independent oracle: flood outside air over the padded extent with a hash set, then classify each block. */
    private static Map<BlockCell, SurfaceCellState> oracle(Map<BlockCell, ?> blocks) {
        BlockRegion extent = extentOf(blocks);
        Set<BlockCell> outside = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        BlockCell start = extent.min().offset(-1, -1, -1);
        outside.add(start);
        queue.add(start);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] f : faces) {
                BlockCell next = cell.offset(f[0], f[1], f[2]);
                if (next.x() < extent.min().x() - 1 || next.y() < extent.min().y() - 1
                        || next.z() < extent.min().z() - 1 || next.x() > extent.max().x() + 1
                        || next.y() > extent.max().y() + 1 || next.z() > extent.max().z() + 1) {
                    continue;
                }
                if (!blocks.containsKey(next) && outside.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        Map<BlockCell, SurfaceCellState> states = new HashMap<>();
        for (BlockCell cell : blocks.keySet()) {
            SurfaceCellState state = SurfaceCellState.INTERIOR;
            for (int[] f : faces) {
                BlockCell next = cell.offset(f[0], f[1], f[2]);
                if (outside.contains(next) || !extent.contains(next) && !blocks.containsKey(next)) {
                    state = SurfaceCellState.EXTERIOR;
                    break;
                }
            }
            states.put(cell, state);
        }
        return states;
    }

    /** Delegates to the fake port, counting section reads and refusing one section as not resident on request. */
    private static final class CountingPort implements ShipBlockPort {
        private final ShipBlockPort delegate;
        long reads;
        private int[] refused;

        CountingPort(ShipBlockPort delegate) {
            this.delegate = delegate;
        }

        void refuse(int[] section) {
            refused = section;
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return delegate.extentOf(ship);
        }

        @Override
        public long maxSampleRegionCells() {
            return delegate.maxSampleRegionCells();
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            return delegate.sample(ship, cell);
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            return delegate.sampleRegion(ship, region);
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            return delegate.commit(plan);
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            return delegate.commitWithoutStructureNotification(plan);
        }

        @Override
        public boolean supportsSectionReads() {
            return delegate.supportsSectionReads();
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle ship, int sectionX, int sectionY, int sectionZ) {
            reads++;
            if (refused != null && refused[0] == sectionX && refused[1] == sectionY && refused[2] == sectionZ) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, ship));
            }
            return delegate.readSection(ship, sectionX, sectionY, sectionZ);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            delegate.addStructureListener(listener);
        }
    }
}
