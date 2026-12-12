package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HorizonHullTest {
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private static final Map<BlockTypeId, Integer> FIT = Map.ofEntries(
            Map.entry(PowerTypes.REACTOR_CORE_BLOCK, 16),
            Map.entry(PowerTypes.STORAGE_BLOCK, 8),
            Map.entry(ShieldEmitterTypes.EMITTER_BLOCK, 8),
            Map.entry(HullFieldTypes.EMITTER_BLOCK, 12),
            Map.entry(WeaponTypes.PHASER_ARRAY_BLOCK, 8),
            Map.entry(WeaponTypes.BEAM_MOUNT_BLOCK, 4),
            Map.entry(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, 2),
            Map.entry(WeaponTypes.FLAK_CANNON_BLOCK, 4),
            Map.entry(LauncherTypes.LAUNCHER_MOUNT_BLOCK, 2),
            Map.entry(LauncherTypes.MAGAZINE_BLOCK, 4),
            Map.entry(PointDefenseTypes.MOUNT_BLOCK, 4),
            Map.entry(ThrusterTypes.MAIN_ENGINE_BLOCK, 50),
            Map.entry(ThrusterTypes.LIFT_ENGINE_BLOCK, 24),
            Map.entry(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, 16),
            Map.entry(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, 8),
            Map.entry(GravityGeneratorTypes.GENERATOR_BLOCK, 8),
            Map.entry(WarpCoilTypes.COIL_BLOCK, 6),
            Map.entry(ComputerCoreTypes.CORE_BLOCK, 1),
            Map.entry(SensorTypes.SEARCH_ARRAY_BLOCK, 1),
            Map.entry(SensorTypes.SURVEY_ARRAY_BLOCK, 1),
            Map.entry(TractorTypes.EMITTER_BLOCK, 1),
            Map.entry(TransporterTypes.CORE_BLOCK, 1),
            Map.entry(TransporterTypes.BUFFER_BLOCK, 1),
            Map.entry(TransporterTypes.PAD_BLOCK, 1),
            Map.entry(TransporterTypes.EMITTER_BLOCK, 1),
            Map.entry(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, 1),
            Map.entry(EndeavourHull.HULL_CAMERA, 6));

    @Test
    void deterministicFourDeckHullHasTheCompleteStandardFit() {
        Blueprint hull = HorizonHull.blueprint();
        assertEquals(hull.blocks(), HorizonHull.blueprint().blocks());
        assertEquals(16_931, hull.size(), "deterministic cruiser geometry");
        FIT.forEach((type, count) -> assertEquals(count.longValue(),
                hull.blocks().values().stream().filter(p -> p.type().equals(type)).count(), type.toString()));
        for (int floor : new int[] {1, 6, 11, 16}) {
            assertTrue(hull.blocks().containsKey(new BlockCell(0, floor, 0)));
            assertTrue(!hull.blocks().containsKey(new BlockCell(0, floor + 1, 0)));
        }
        assertTrue(hull.rooms().size() >= 10);
    }

    @Test
    void everyFittedSystemTouchesOneContinuousGeneratingNetwork() {
        Map<BlockCell, Blueprint.Placement> blocks = HorizonHull.blueprint().blocks();
        Set<BlockTypeId> nodes = Set.of(PowerTypes.CONDUIT_BLOCK, PowerTypes.REACTOR_CORE_BLOCK,
                PowerTypes.STORAGE_BLOCK);
        Set<BlockCell> reached = new HashSet<>();
        ArrayDeque<BlockCell> pending = new ArrayDeque<>();
        BlockCell root = new BlockCell(0, 1, -30);
        pending.add(root);
        reached.add(root);
        while (!pending.isEmpty()) {
            BlockCell here = pending.removeFirst();
            for (int[] face : FACES) {
                BlockCell next = here.offset(face[0], face[1], face[2]);
                Blueprint.Placement p = blocks.get(next);
                if (p != null && nodes.contains(p.type()) && reached.add(next)) {
                    pending.add(next);
                }
            }
        }
        blocks.forEach((cell, placement) -> {
            if (nodes.contains(placement.type())) {
                assertTrue(reached.contains(cell), "isolated power node at " + cell);
            } else if (FIT.containsKey(placement.type()) || placement.type().equals(PresetDroneBays.FEED)) {
                boolean connected = false;
                for (int[] face : FACES) {
                    connected |= reached.contains(cell.offset(face[0], face[1], face[2]));
                }
                assertTrue(connected, "isolated " + placement.type() + " at " + cell);
            }
        });
    }

    @Test
    void sheIsLetGoOnceSheIsWholeAndBeforeTheHelmFliesHer() {
        var labels = SandboxScenario.horizonBuild().stream().map(ScenarioStep::label).toList();
        int letGo = labels.indexOf("horizon-let-go");
        int boarded = labels.indexOf("horizon-setup-engineer");
        assertTrue(letGo > 0 && letGo < boarded,
                "her streamed build's hold is released once she is whole, before her crew fly her: " + labels);
    }
}
