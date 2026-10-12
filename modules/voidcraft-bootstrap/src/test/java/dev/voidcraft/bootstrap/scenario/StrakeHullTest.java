package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Pins the USS Strake's size, STANDARD-class combat fit, viewscreen integrity, and that every
 * attached load in the final blueprint still has a face-adjacent power node (ADR-0016).
 */
class StrakeHullTest {

    /** Committed block count of {@link StrakeHull#blueprint()}. Updated when the hull changes. */
    static final int BLOCKS = 9_154;

    private static final Set<BlockTypeId> POWER_NODES = Set.of(
            PowerTypes.CONDUIT_BLOCK,
            PowerTypes.REACTOR_CORE_BLOCK,
            PowerTypes.GENERATOR_BLOCK,
            PowerTypes.STORAGE_BLOCK,
            PowerTypes.BREAKER_BLOCK,
            PowerTypes.CONSUMER_BLOCK);

    @Test
    void sheIsAboutTenThousandBlocksWithStandardPhasersAndTractor() {
        Blueprint hull = StrakeHull.blueprint();
        assertEquals(BLOCKS, hull.size(), "Strake block count drifted; update docs/uss-strake.md with it");
        assertTrue(BLOCKS >= 9_000 && BLOCKS <= 11_000);

        Map<BlockCell, Blueprint.Placement> blocks = hull.blocks();
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.PORT_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.STARBOARD_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.AFT_PHASER).type());
        assertEquals(TractorTypes.EMITTER_BLOCK, blocks.get(StrakeHull.TRACTOR).type());
        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, blocks.get(StrakeHull.AIRLOCK_CONTROLLER).type(),
                "airlock controller must survive every later fill pass");
        assertFalse(blocks.values().stream().anyMatch(p -> p.type().path().endsWith("_capital")),
                "Strake must not carry capital-class blocks");
        assertFalse(blocks.values().stream()
                        .anyMatch(p -> p.type().path().endsWith("_light") && !p.type().path().equals("light_strip")),
                "Strake combat fit is STANDARD, not light");
    }

    @Test
    void mainViewscreenSurvivesEveryPlacementPassAndSitsOnTheCommandSightline() {
        Map<BlockCell, Blueprint.Placement> blocks = StrakeHull.blueprint().blocks();
        int screenCells = 0;
        for (int x = -StrakeHull.SCREEN_HALF_WIDTH; x <= StrakeHull.SCREEN_HALF_WIDTH; x++) {
            for (int y = StrakeHull.SCREEN_LOW; y <= StrakeHull.SCREEN_HIGH; y++) {
                BlockCell cell = new BlockCell(x, y, StrakeHull.SCREEN_Z);
                assertEquals(StrakeHull.VIEWSCREEN, blocks.get(cell).type(),
                        "viewscreen punched through at " + cell);
                screenCells++;
            }
        }
        assertEquals(20, screenCells);
        // Open air from Helm / Tactical / Captain to the screen — no conduit pillars on the corridor.
        // Consoles may sit in this volume; anything else at eye height is a sightline failure.
        Set<BlockCell> stations = Set.of(
                StrakeHull.HELM, StrakeHull.TACTICAL, StrakeHull.CAPTAIN,
                StrakeHull.OPERATIONS, StrakeHull.VIEWER, StrakeHull.SCIENCE,
                StrakeHull.DAMAGE_CONTROL, StrakeHull.ENGINEERING, StrakeHull.BRIDGE_VIEWPORT);
        for (int z = StrakeHull.BRIDGE_BULKHEAD + 1; z < StrakeHull.SCREEN_Z; z++) {
            for (int x = -StrakeHull.SCREEN_HALF_WIDTH; x <= StrakeHull.SCREEN_HALF_WIDTH; x++) {
                for (int y = 2; y <= StrakeHull.SCREEN_HIGH; y++) {
                    BlockCell eye = new BlockCell(x, y, z);
                    if (stations.contains(eye)) {
                        continue;
                    }
                    assertFalse(blocks.containsKey(eye), "command sightline blocked at " + eye);
                }
            }
        }
        // Standing headroom above Helm (at least y=3 and y=4 clear).
        assertFalse(blocks.containsKey(new BlockCell(StrakeHull.HELM.x(), 3, StrakeHull.HELM.z())));
        assertFalse(blocks.containsKey(new BlockCell(StrakeHull.HELM.x(), 4, StrakeHull.HELM.z())));
    }

    @Test
    void everyRequiredHardpointHasAFaceAdjacentPowerNodeInTheFinalBlueprint() {
        Map<BlockCell, Blueprint.Placement> blocks = StrakeHull.blueprint().blocks();
        Map<String, BlockCell> hardpoints = new LinkedHashMap<>();
        hardpoints.put("beam", StrakeHull.BEAM);
        hardpoints.put("launcher", StrakeHull.LAUNCHER);
        hardpoints.put("port_phaser", StrakeHull.PORT_PHASER);
        hardpoints.put("starboard_phaser", StrakeHull.STARBOARD_PHASER);
        hardpoints.put("aft_phaser", StrakeHull.AFT_PHASER);
        hardpoints.put("point_defense", StrakeHull.POINT_DEFENSE);
        hardpoints.put("tractor", StrakeHull.TRACTOR);
        hardpoints.put("survey", StrakeHull.SURVEY_ARRAY);
        hardpoints.put("search", StrakeHull.SEARCH_ARRAY);
        hardpoints.put("forward_emitter", StrakeHull.FORWARD_EMITTER);
        hardpoints.put("aft_emitter", StrakeHull.AFT_EMITTER);
        hardpoints.put("port_emitter", StrakeHull.PORT_EMITTER);
        hardpoints.put("starboard_emitter", StrakeHull.STARBOARD_EMITTER);
        hardpoints.put("dorsal_emitter", StrakeHull.DORSAL_EMITTER);
        hardpoints.put("ventral_emitter", StrakeHull.VENTRAL_EMITTER);
        hardpoints.put("airlock", StrakeHull.AIRLOCK_CONTROLLER);
        for (int i = 0; i < StrakeHull.LIFE_SUPPORT.size(); i++) {
            hardpoints.put("life_support_" + i, StrakeHull.LIFE_SUPPORT.get(i));
        }
        for (int i = 0; i < StrakeHull.GRAVITY_GENERATORS.size(); i++) {
            hardpoints.put("gravity_" + i, StrakeHull.GRAVITY_GENERATORS.get(i));
        }
        for (int i = 0; i < StrakeHull.MAIN_ENGINES.size(); i++) {
            hardpoints.put("main_" + i, StrakeHull.MAIN_ENGINES.get(i));
        }
        for (int i = 0; i < StrakeHull.LIFT_ENGINES.size(); i++) {
            hardpoints.put("lift_" + i, StrakeHull.LIFT_ENGINES.get(i));
        }
        for (int i = 0; i < StrakeHull.MANEUVERING.size(); i++) {
            hardpoints.put("maneuver_" + i, StrakeHull.MANEUVERING.get(i));
        }
        for (int i = 0; i < StrakeHull.CAMERAS.size(); i++) {
            hardpoints.put("camera_" + i, StrakeHull.CAMERAS.get(i).cell());
        }
        for (int i = 0; i < StrakeHull.WARP_CORE.size(); i++) {
            hardpoints.put("reactor_" + i, StrakeHull.WARP_CORE.get(i));
        }
        for (int i = 0; i < StrakeHull.STORAGE.size(); i++) {
            hardpoints.put("storage_" + i, StrakeHull.STORAGE.get(i));
        }
        hardpoints.put("breaker", StrakeHull.BREAKER);

        List<String> orphaned = new ArrayList<>();
        for (Map.Entry<String, BlockCell> entry : hardpoints.entrySet()) {
            if (!hasFaceAdjacentPowerNode(blocks, entry.getValue())) {
                orphaned.add(entry.getKey() + "@" + entry.getValue());
            }
        }
        assertTrue(orphaned.isEmpty(), "unfed hardpoints (no face-adjacent power node):\n  "
                + String.join("\n  ", orphaned));
    }

    @Test
    void everyConduitHasAFacePathToAReactor() {
        Map<BlockCell, Blueprint.Placement> blocks = StrakeHull.blueprint().blocks();
        Set<BlockCell> graph = new HashSet<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : blocks.entrySet()) {
            if (POWER_NODES.contains(entry.getValue().type())) {
                graph.add(entry.getKey());
            }
        }
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        Set<BlockCell> reachable = new HashSet<>();
        for (BlockCell core : StrakeHull.WARP_CORE) {
            assertTrue(graph.contains(core), "reactor missing at " + core);
            queue.add(core);
            reachable.add(core);
        }
        int[][] offs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] o : offs) {
                BlockCell next = new BlockCell(cell.x() + o[0], cell.y() + o[1], cell.z() + o[2]);
                if (graph.contains(next) && reachable.add(next)) {
                    queue.add(next);
                }
            }
        }
        List<String> islands = new ArrayList<>();
        for (BlockCell cell : graph) {
            if (!reachable.contains(cell) && blocks.get(cell).type().equals(PowerTypes.CONDUIT_BLOCK)) {
                islands.add(cell.toString());
            }
        }
        assertTrue(islands.isEmpty(), "conduit islands with no path to a reactor:\n  "
                + String.join("\n  ", islands));
    }

    @Test
    void fittedTypesArePresentAtTheirDeclaredCells() {
        Map<BlockCell, Blueprint.Placement> blocks = StrakeHull.blueprint().blocks();
        assertEquals(WeaponTypes.BEAM_MOUNT_BLOCK, blocks.get(StrakeHull.BEAM).type());
        assertEquals(LauncherTypes.LAUNCHER_MOUNT_BLOCK, blocks.get(StrakeHull.LAUNCHER).type());
        assertEquals(PointDefenseTypes.MOUNT_BLOCK, blocks.get(StrakeHull.POINT_DEFENSE).type());
        assertEquals(SensorTypes.SURVEY_ARRAY_BLOCK, blocks.get(StrakeHull.SURVEY_ARRAY).type());
        assertEquals(SensorTypes.SEARCH_ARRAY_BLOCK, blocks.get(StrakeHull.SEARCH_ARRAY).type());
        assertEquals(ShieldEmitterTypes.EMITTER_BLOCK, blocks.get(StrakeHull.FORWARD_EMITTER).type());
        assertEquals(ShieldEmitterTypes.EMITTER_BLOCK, blocks.get(StrakeHull.PORT_EMITTER).type());
        assertEquals(StrakeHull.HULL_CAMERA, blocks.get(StrakeHull.CAMERAS.get(0).cell()).type());
        assertEquals(ThrusterTypes.MAIN_ENGINE_BLOCK, blocks.get(StrakeHull.MAIN_ENGINES.get(0)).type());
        assertEquals(GravityGeneratorTypes.GENERATOR_BLOCK,
                blocks.get(StrakeHull.GRAVITY_GENERATORS.get(0)).type());
        assertEquals(ScenarioHulls.HELM_CONSOLE, blocks.get(StrakeHull.HELM).type());
        assertEquals(ScenarioHulls.TACTICAL_CONSOLE, blocks.get(StrakeHull.TACTICAL).type());
    }

    private static boolean hasFaceAdjacentPowerNode(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        if (isPowerNode(blocks, cell)) {
            return true;
        }
        int[][] offs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] o : offs) {
            if (isPowerNode(blocks, new BlockCell(cell.x() + o[0], cell.y() + o[1], cell.z() + o[2]))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPowerNode(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        Blueprint.Placement placement = blocks.get(cell);
        return placement != null && POWER_NODES.contains(placement.type());
    }
}
