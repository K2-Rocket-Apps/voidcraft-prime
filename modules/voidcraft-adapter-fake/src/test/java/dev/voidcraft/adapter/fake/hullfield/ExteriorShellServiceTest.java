package dev.voidcraft.adapter.fake.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.hullfield.ExteriorShell;
import dev.voidcraft.domain.hullfield.ExteriorShellService;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ExteriorShellService} (ADR-0148 D2) against an independently coded flood-fill oracle, on hollow, L-shaped
 * and holed hulls, and its per-tick section budget.
 */
class ExteriorShellServiceTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plating");

    private final FakeShipWorld world = new FakeShipWorld();
    private long tick = 10L;

    ExteriorShellServiceTest() {
        world.sectionReads(true);
    }

    @Test
    @DisplayName("a hollow box: only its outer skin is exterior, never its inner walls")
    void hollowBox() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 9, 7, 13);
        ShipKey ship = add(blocks);
        ExteriorShell shell = scan(ship);
        assertEquals(oracle(blocks), cells(shell));
        assertFalse(shell.isExterior(new BlockCell(1, 1, 1)), "air inside is not hull");
        assertTrue(shell.isExterior(new BlockCell(0, 3, 6)));
        assertFalse(shell.coarse());
    }

    @Test
    @DisplayName("an L-shaped hull with a solid core: the oracle and the service agree cell for cell")
    void lShape() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 20; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 6; z++) {
                    blocks.put(new BlockCell(x, y, z), PLATE);
                }
            }
        }
        for (int x = 0; x < 5; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 6; z < 24; z++) {
                    blocks.put(new BlockCell(x, y, z), PLATE);
                }
            }
        }
        ShipKey ship = add(blocks);
        assertEquals(oracle(blocks), cells(scan(ship)));
    }

    @Test
    void waterAgainstTheHullDoesNotBuryItOrTurnIntoHullInsideTheRoom() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 9, 7, 13);
        BlockCell plate = new BlockCell(9, 3, 6);
        BlockCell outside = plate.offset(1, 0, 0);
        BlockCell inside = plate.offset(-1, 0, 0);
        blocks.put(outside, new BlockTypeId("minecraft", "water"));
        blocks.put(inside, new BlockTypeId("minecraft", "fire"));
        ExteriorShell shell = scan(add(blocks));
        assertTrue(shell.isExterior(plate));
        assertFalse(shell.isExterior(outside));
        assertTrue(shell.isInterior(inside));
    }

    @Test
    @DisplayName("an open breach exposes the room behind it; a breach field closes it again without being hull")
    void breachExposesAndAFieldSeals() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 9, 7, 13);
        BlockCell hole = new BlockCell(9, 3, 6);
        BlockCell innerWall = new BlockCell(1, 3, 6);
        blocks.put(innerWall, PLATE);
        ShipKey ship = add(blocks);
        assertFalse(scan(ship).isExterior(innerWall), "sealed: an inner fitting is not exterior");
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(hole));
        ExteriorShell breached = rescan(ship);
        assertTrue(breached.isExterior(innerWall), "the open breach lets outside air reach it");
        world.authorBlockChange(ship, new BlockMutation.SetBlock(hole, HullFieldTypes.BREACH_FIELD_BLOCK));
        ExteriorShell sealed = rescan(ship);
        assertFalse(sealed.isExterior(innerWall), "the field seals the room again");
        assertFalse(sealed.isExterior(hole), "the field itself is not a polarized cell");
    }

    @Test
    @DisplayName("every exterior cell is in exactly one of the six sections, and the bow is FORWARD")
    void sections() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 9, 7, 29);
        ShipKey ship = add(blocks);
        ExteriorShell shell = scan(ship);
        int total = shell.sectionCounts().values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(shell.exteriorCount(), total);
        assertEquals(ShieldRegion.FORWARD, shell.sectionOf(new BlockCell(4, 3, 29)));
        assertEquals(ShieldRegion.AFT, shell.sectionOf(new BlockCell(4, 3, 0)));
        assertEquals(ShieldRegion.DORSAL, shell.sectionOf(new BlockCell(4, 7, 15)));
    }

    @Test
    @DisplayName("never more than its section budget a tick, and a settled hull is not read again")
    void budget() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 70, 20, 90);
        ShipKey ship = add(blocks);
        ExteriorShellService service = service();
        long before = service.sectionsRead();
        for (int i = 0; i < 400 && service.shell(ship).isEmpty(); i++) {
            long reads = service.sectionsRead();
            service.demand(ship, now());
            service.tick(now());
            assertTrue(service.sectionsRead() - reads <= ExteriorShellService.SECTIONS_PER_TICK);
        }
        assertTrue(service.shell(ship).isPresent());
        long settled = service.sectionsRead();
        for (int i = 0; i < 200; i++) {
            service.demand(ship, now());
            service.tick(now());
        }
        assertEquals(settled, service.sectionsRead(), "an unchanged hull is not rescanned");
        assertTrue(settled > before);
    }

    @Test
    @DisplayName("Issue #600: a capital hull past the old 2M-cell bound gets an exact shell, over ticks, within budget")
    void capitalHullIsExactAndBounded() {
        // A Tempest-sized hull: 132 x 82 x 262 padded = 2.84 million cells, above the old coarse bound, with a
        // reactor standing in her hold.
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 129, 79, 259);
        BlockCell machinery = new BlockCell(60, 1, 120);
        blocks.put(machinery, PLATE);
        long padded = 132L * 82 * 262;
        assertTrue(padded > 2_000_000L && padded <= ExteriorShellService.MAX_FLOOD_CELLS);
        ShipKey ship = add(blocks);
        ExteriorShellService service = service();
        long lastRead = -1;
        int ticksAfterReading = 0;
        ExteriorShell shell = null;
        for (int i = 0; i < 4000 && shell == null; i++) {
            long reads = service.sectionsRead();
            service.demand(ship, now());
            service.tick(now());
            if (service.sectionsRead() == reads && reads > 0) {
                ticksAfterReading++;
            } else {
                lastRead = service.sectionsRead();
            }
            if (service.shell(ship).isPresent() && !service.scanning(ship)) {
                shell = service.shell(ship).orElseThrow();
            }
        }
        assertTrue(shell != null && lastRead > 0, "the shell was built");
        assertFalse(shell.coarse(), "flooded exactly, not every block counted as exterior");
        assertFalse(shell.isExterior(machinery), "her reactor is not hull she polarizes");
        assertTrue(shell.isInterior(new BlockCell(60, 40, 130)), "her hold is enclosed air");
        assertEquals(blocks.size() - 1, shell.exteriorCount(), "every plate of her outer walls, nothing more");
        assertTrue(ticksAfterReading >= 2,
                "the flood was spread over ticks, " + ExteriorShellService.FLOOD_CELLS_PER_TICK + " cells a tick: "
                        + ticksAfterReading);
    }

    @Test
    @DisplayName("Issue #661: a hull past the flood bound is coarse, and its copy is spread over ticks within budget")
    void coarseHullIsCopiedWithinBudget() {
        // 302 x 102 x 302 padded = 9.3 million cells, over MAX_FLOOD_CELLS; about 300,000 plates, over a tick's budget.
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 299, 99, 299);
        assertTrue(302L * 102 * 302 > ExteriorShellService.MAX_FLOOD_CELLS);
        assertTrue(blocks.size() > ExteriorShellService.FLOOD_CELLS_PER_TICK);
        ShipKey ship = add(blocks);
        ExteriorShellService service = service();
        int ticksAfterReading = 0;
        ExteriorShell shell = null;
        for (int i = 0; i < 8000 && shell == null; i++) {
            long reads = service.sectionsRead();
            service.demand(ship, now());
            service.tick(now());
            if (service.sectionsRead() == reads && reads > 0) {
                ticksAfterReading++;
            }
            if (service.shell(ship).isPresent() && !service.scanning(ship)) {
                shell = service.shell(ship).orElseThrow();
            }
        }
        assertTrue(shell != null, "the shell was built");
        assertTrue(shell.coarse(), "past the bound every block counts");
        assertEquals(blocks.size(), shell.exteriorCount());
        assertTrue(ticksAfterReading >= 1 && ticksAfterReading <= blocks.size()
                / ExteriorShellService.FLOOD_CELLS_PER_TICK + 1,
                "the copy took more than the last read's tick, within the budget: " + ticksAfterReading);
    }

    @Test
    @DisplayName("the struck cell of an impact on the skin is the exterior cell under it")
    void struck() {
        Map<BlockCell, BlockTypeId> blocks = hollowBox(0, 0, 0, 9, 7, 13);
        ShipKey ship = add(blocks);
        ExteriorShell shell = scan(ship);
        assertEquals(new BlockCell(9, 3, 6), shell.struck(new ModelPoint(10.05, 3.5, 6.5), 2).orElseThrow());
        assertTrue(shell.struck(new ModelPoint(40, 40, 40), 2).isEmpty());
    }

    private ExteriorShellService service;

    private ExteriorShellService service() {
        if (service == null) {
            service = new ExteriorShellService(world.directory(), world.blocks());
            world.blocks().addStructureListener(service);
        }
        return service;
    }

    private ShipKey add(Map<BlockCell, BlockTypeId> blocks) {
        return world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN, new WorldPoint(0, 64, 0),
                Rotation.IDENTITY, 1.0), new MassProperties(10_000.0, new ModelPoint(4, 3, 6)), blocks);
    }

    private ExteriorShell scan(ShipKey ship) {
        ExteriorShellService shells = service();
        for (int i = 0; i < 2000; i++) {
            shells.demand(ship, now());
            shells.tick(now());
            if (shells.shell(ship).isPresent() && !shells.scanning(ship)) {
                return shells.shell(ship).orElseThrow();
            }
        }
        throw new AssertionError("no shell");
    }

    private ExteriorShell rescan(ShipKey ship) {
        long generation = service().shell(ship).orElseThrow().generation();
        for (int i = 0; i < 2000; i++) {
            service().demand(ship, now());
            service().tick(now());
            ExteriorShell shell = service().shell(ship).orElseThrow();
            if (shell.generation() > generation && !service().scanning(ship)) {
                return shell;
            }
        }
        throw new AssertionError("no rescan");
    }

    private TickStamp now() {
        return new TickStamp(tick++);
    }

    private static Set<BlockCell> cells(ExteriorShell shell) {
        return new HashSet<>(shell.cells());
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

    /** An independent oracle: flood outside air over a padded box with a hash set, then keep blocks touching it. */
    private static Set<BlockCell> oracle(Map<BlockCell, BlockTypeId> blocks) {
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
        Set<BlockCell> outside = new HashSet<>();
        Deque<BlockCell> queue = new ArrayDeque<>();
        BlockCell start = new BlockCell(minX - 1, minY - 1, minZ - 1);
        outside.add(start);
        queue.add(start);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] f : faces) {
                BlockCell next = cell.offset(f[0], f[1], f[2]);
                if (next.x() < minX - 1 || next.y() < minY - 1 || next.z() < minZ - 1
                        || next.x() > maxX + 1 || next.y() > maxY + 1 || next.z() > maxZ + 1) {
                    continue;
                }
                if (!blocks.containsKey(next) && outside.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        Set<BlockCell> exterior = new HashSet<>();
        for (BlockCell cell : blocks.keySet()) {
            for (int[] f : faces) {
                if (outside.contains(cell.offset(f[0], f[1], f[2]))) {
                    exterior.add(cell);
                    break;
                }
            }
        }
        return exterior;
    }
}
