package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Pins the Halcyon-class runabout (ADR-0130): her size, her light-class fit, one Conn seat with room to stand up from
 * it, a sealed one-cell airlock, every mount looking out, and every load fed from her reactor.
 */
class HalcyonHullTest {

    /** Committed block count of {@link HalcyonHull#blueprint()}. Updated deliberately when the hull changes. */
    static final int BLOCKS = 686;

    private static final Blueprint HULL = HalcyonHull.blueprint();

    @Test
    void sheIsASmallLightCraftThatFitsHerArena() {
        assertEquals(BLOCKS, HULL.size(), "Halcyon block count drifted; update docs/halcyon.md with it");
        assertTrue(BLOCKS <= 2_600, "the plan's envelope is at most 2,600 blocks");
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : HULL.blocks().keySet()) {
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minY = Math.min(minY, cell.y());
            maxY = Math.max(maxY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }
        assertEquals(List.of(-7, 7, 0, 4, -10, 12), List.of(minX, maxX, minY, maxY, minZ, maxZ),
                "fifteen wide across her wings, five high, twenty-three long");
        ArenaPlan arena = HalcyonHull.ARENA;
        assertTrue(minX >= arena.minDx() && maxX <= arena.maxDx() && minZ >= arena.minDz() && maxZ <= arena.maxDz()
                && maxY < arena.height(), "she fits ship spawn's arena");
        for (Blueprint.Placement placed : HULL.blocks().values()) {
            String path = placed.type().path();
            assertFalse(path.endsWith("_capital") || path.startsWith("capital_"), "no capital block: " + path);
        }
    }

    @Test
    void herOneSeatIsAConnSeatFacingTheBowWithRoomToStandUp() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        assertEquals(HalcyonHull.CONN_SEAT, blocks.get(HalcyonHull.CONN).type());
        assertEquals(BlockFacing.SOUTH, blocks.get(HalcyonHull.CONN).facing().orElseThrow(), "she faces +Z, her bow");
        assertEquals(HalcyonHull.CONN_SEAT_BACK, blocks.get(HalcyonHull.CONN_BACK).type());
        long seats = blocks.values().stream().filter(p -> p.type().path().endsWith("_console")
                || p.type().equals(HalcyonHull.CONN_SEAT)).count();
        assertEquals(1, seats, "one seat runs her: no console anywhere");
        // ADR-0129 D5's first choice, the cell in front of the seat, has a body's room.
        BlockCell front = new BlockCell(HalcyonHull.CONN.x(), HalcyonHull.CONN.y(), HalcyonHull.CONN.z() + 1);
        assertFalse(blocks.containsKey(front));
        assertFalse(blocks.containsKey(new BlockCell(front.x(), front.y() + 1, front.z())));
        // ...and a floor under it, so standing up into a ship with no gravity does not leave the pilot floating.
        assertTrue(blocks.containsKey(new BlockCell(front.x(), front.y() - 1, front.z())),
                "a floor under the front cell");
        // Her canopy: what the seated pilot looks through is clear glass ahead, overhead and either side, from the
        // dash up; the windshield's top edge and the canopy's shoulders are raked panes.
        for (BlockCell glass : List.of(new BlockCell(0, 2, HalcyonHull.BOW), new BlockCell(0, 3, HalcyonHull.BOW),
                new BlockCell(0, HalcyonHull.ROOF, 8), new BlockCell(HalcyonHull.HALF_WIDTH, 1, 8),
                new BlockCell(HalcyonHull.HALF_WIDTH, 2, 8), new BlockCell(-HalcyonHull.HALF_WIDTH, 3, 8))) {
            assertEquals(HalcyonHull.CANOPY, blocks.get(glass).type(), "canopy at " + glass);
        }
        for (BlockCell rake : List.of(new BlockCell(0, HalcyonHull.ROOF, HalcyonHull.BOW),
                new BlockCell(HalcyonHull.HALF_WIDTH, HalcyonHull.ROOF, 8))) {
            assertEquals(HalcyonHull.CANOPY_RAKE, blocks.get(rake).type(), "raked pane at " + rake);
        }
        // Nothing opaque stands between the seated eye and the windshield above the dash.
        for (int z = HalcyonHull.CONN.z() + 1; z < HalcyonHull.BOW; z++) {
            for (int y = 2; y <= 3; y++) {
                assertFalse(blocks.containsKey(new BlockCell(0, y, z)), "the sightline is clear at z " + z);
            }
        }
    }

    @Test
    void herDownThrustersStandOverHerCentreOfMass() {
        // Every block weighs the same to Valkyrien Skies (vs_mass lists none of hers), so her centre of mass is her
        // blocks' centroid. A vertical thrust off it in x or z is a roll or pitch couple: live, her down pair 6 m aft
        // pitched her 40 degrees on a weightless Down, because only an aft lift engine pushing up could cancel it.
        var cells = HULL.blocks().keySet();
        double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        double tx = HalcyonHull.DOWN_THRUSTERS.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double tz = HalcyonHull.DOWN_THRUSTERS.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        assertEquals(cx, tx, 1.0, "down thrusters' centroid x against her centre of mass x");
        assertEquals(cz, tz, 1.0, "down thrusters' centroid z against her centre of mass z");
        for (BlockCell cell : HalcyonHull.DOWN_THRUSTERS) {
            assertEquals(BlockFacing.UP, HULL.blocks().get(cell).facing().orElseThrow(), "exhausting up at " + cell);
        }
    }

    @Test
    void eachEmitterServesTheFaceItIsNamedFor() {
        // ADR-0048 D2: an emitter's face is where its cell classifies against the field box fitted to her extent.
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : HULL.blocks().keySet()) {
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minY = Math.min(minY, cell.y());
            maxY = Math.max(maxY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(BlockRegion.between(
                new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)), ShieldFieldGeometry.standard());
        Map<BlockCell, ShieldRegion> expected = Map.of(HalcyonHull.FORWARD_EMITTER, ShieldRegion.FORWARD,
                HalcyonHull.AFT_EMITTER, ShieldRegion.AFT, HalcyonHull.PORT_EMITTER, ShieldRegion.PORT,
                HalcyonHull.STARBOARD_EMITTER, ShieldRegion.STARBOARD, HalcyonHull.DORSAL_EMITTER, ShieldRegion.DORSAL,
                HalcyonHull.VENTRAL_EMITTER, ShieldRegion.VENTRAL);
        assertEquals(HalcyonHull.EMITTERS.size(), expected.size());
        List<String> wrong = new ArrayList<>();
        for (BlockCell emitter : HalcyonHull.EMITTERS) {
            ShieldRegion region = ShieldClassifier.classifyLocalPoint(field, emitter.centreInModel()).orElseThrow();
            if (region != expected.get(emitter)) {
                wrong.add(emitter + " serves " + region + ", not " + expected.get(emitter));
            }
        }
        assertTrue(wrong.isEmpty(), "emitters on the wrong face:\n  " + String.join("\n  ", wrong));
    }

    @Test
    void herAirlockIsOneSealedCellBetweenTwoPressureDoors() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, blocks.get(HalcyonHull.AIRLOCK_CONTROLLER).type());
        for (BlockCell door : HalcyonHull.OUTER_HATCH) {
            assertEquals(AtmosphereTypes.PRESSURE_DOOR, blocks.get(door).type());
        }
        for (BlockCell door : HalcyonHull.INNER_HATCH) {
            assertEquals(AtmosphereTypes.PRESSURE_DOOR, blocks.get(door).type());
        }
        for (int y = 1; y <= 2; y++) {
            BlockCell lock = new BlockCell(3, y, -1);
            assertFalse(blocks.containsKey(lock), "the lock is open inside at " + lock);
            for (BlockCell side : HalcyonHull.neighbours(lock)) {
                if (side.y() != y) {
                    continue;
                }
                assertTrue(blocks.containsKey(side), "the lock is walled at " + side);
            }
        }
        assertTrue(blocks.containsKey(new BlockCell(3, 3, -1)) && blocks.containsKey(HalcyonHull.AIRLOCK_CONTROLLER),
                "roofed and floored");
        // The airlock keeper's zones agree with the cells.
        assertEquals(SandboxScenario.Zone.LOCK, SandboxScenario.Zone.halcyon(
                new dev.voidcraft.model.space.ModelPoint(3.5, 1.0, -0.5)));
        assertEquals(SandboxScenario.Zone.OUTSIDE, SandboxScenario.Zone.halcyon(
                new dev.voidcraft.model.space.ModelPoint(6.0, 0.0, -0.5)));
        assertEquals(SandboxScenario.Zone.INSIDE, SandboxScenario.Zone.halcyon(
                new dev.voidcraft.model.space.ModelPoint(1.5, 1.0, -0.5)));
    }

    @Test
    void everyMountLooksOutIntoOpenSpace() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        List<String> buried = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : blocks.entrySet()) {
            Blueprint.Placement placed = entry.getValue();
            String path = placed.type().path();
            boolean mount = path.startsWith("main_engine") || path.startsWith("lift_engine")
                    || path.startsWith("thruster") || path.startsWith("phaser_array")
                    || path.startsWith("launcher_mount") || path.startsWith("pointdefense_mount")
                    || path.startsWith("search_array") || path.startsWith("survey_array");
            if (!mount) {
                continue;
            }
            BlockFacing facing = placed.facing().orElseThrow(() -> new AssertionError(path + " has no facing"));
            BlockCell cell = entry.getKey();
            BlockCell ahead = new BlockCell(cell.x() + facing.stepX(), cell.y() + facing.stepY(),
                    cell.z() + facing.stepZ());
            if (blocks.containsKey(ahead)) {
                buried.add(path + "@" + cell + " facing " + facing + " into " + blocks.get(ahead).type());
            }
        }
        assertTrue(buried.isEmpty(), "mounts facing a wall:\n  " + String.join("\n  ", buried));
    }

    @Test
    void everyLoadTouchesConduitTheReactorFeeds() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Set<BlockTypeId> nodes = Set.of(PowerTypes.CONDUIT_BLOCK);
        Set<BlockCell> network = new HashSet<>();
        Deque<BlockCell> queue = new ArrayDeque<>();
        for (BlockCell next : HalcyonHull.neighbours(HalcyonHull.REACTOR)) {
            if (blocks.containsKey(next) && nodes.contains(blocks.get(next).type()) && network.add(next)) {
                queue.add(next);
            }
        }
        while (!queue.isEmpty()) {
            for (BlockCell next : HalcyonHull.neighbours(queue.poll())) {
                if (blocks.containsKey(next) && nodes.contains(blocks.get(next).type()) && network.add(next)) {
                    queue.add(next);
                }
            }
        }
        List<String> dark = new ArrayList<>();
        List<BlockCell> loads = new ArrayList<>(HalcyonHull.loads());
        loads.add(HalcyonHull.BATTERY);
        loads.addAll(HalcyonHull.REACTORS);
        for (BlockCell load : loads) {
            if (HalcyonHull.neighbours(load).stream().noneMatch(network::contains)) {
                dark.add(blocks.get(load).type() + "@" + load);
            }
        }
        assertTrue(dark.isEmpty(), "loads off the reactor's network:\n  " + String.join("\n  ", dark));
    }
}
