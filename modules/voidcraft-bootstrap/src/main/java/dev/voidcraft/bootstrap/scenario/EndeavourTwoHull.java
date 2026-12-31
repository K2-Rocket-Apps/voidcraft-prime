package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Endeavour 2: the {@link EndeavourHull Endeavour} block for block, with <b>everything</b> refitted to
 * CAPITAL wherever a capital block exists (Issue #271 grades, ADR-0070). Every graded component family
 * whose grade set includes CAPITAL — weapons, launcher and magazines, point defense, shields, thrusters
 * and engines, reactor cores and storage, sensors, life support, gravity, hull field, cloak, computer
 * core, tractor — is swapped from its light or standard block to its capital block, in the same cell
 * and facing. Her hull skin becomes {@code voidcraft:capital_hull_plate}. Blocks with no capital twin
 * (consoles, conduit, breaker, doors, airlock controller, windows, ribs, wall panels, lamps, cameras)
 * stay as they are, but for her deck trunk: the conduit has no capital class, and her 16,384 W plant on plain conduit
 * (rated 7,520 W) tripped her breaker the moment every gun burst while her coils charged (ADR-0185), so the run of
 * the deck trunk every branch hangs off is the supercapital trunk (ADR-0174 D7). The Endeavour herself is not touched.
 */
public final class EndeavourTwoHull {

    /** Her scenario name, the one the picker and {@code ship spawn endeavour2} build her under. */
    public static final String SHIP_NAME = "Endeavour 2";

    /** The capital hull plate (docs/component-classes.md): a component-free capital skin block. */
    static final BlockTypeId CAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");

    /** The supercapital power trunk (ADR-0174 D7): 512 W a cell against a plain conduit's 32 W. */
    static final BlockTypeId TRUNK = GradedBlocks.variant(PowerTypes.CONDUIT_BLOCK, ComponentGrade.SUPERCAPITAL);

    /** Her deck trunk, stern to bow along the keel line, in the deck itself: the run every branch hangs off. */
    static final List<BlockCell> DECK_TRUNK = deckTrunk();

    /** Every block id on a ship that has a capital twin, mapped to that twin. */
    static final Map<BlockTypeId, BlockTypeId> CAPITAL = capitalTable();

    private EndeavourTwoHull() {
    }

    /** @return the Endeavour's blueprint with every block that has a capital twin made capital */
    public static Blueprint blueprint() {
        Blueprint refit = capitalRefit(EndeavourHull.blueprint());
        // Same cells: only the conduit's class changes, so no room, branch or fitting moves.
        for (BlockCell cell : DECK_TRUNK) {
            refit.set(cell, TRUNK);
        }
        return refit;
    }

    private static List<BlockCell> deckTrunk() {
        List<BlockCell> trunk = new ArrayList<>();
        for (int z = EndeavourHull.STERN; z <= EndeavourHull.FRONT; z++) {
            trunk.add(new BlockCell(0, 1, z));
        }
        return List.copyOf(trunk);
    }

    /**
     * A copy of a blueprint with every block that has a capital twin swapped for it, same cell and facing.
     *
     * @param source the blueprint to refit; unchanged
     * @return the refit
     */
    static Blueprint capitalRefit(Blueprint source) {
        Blueprint refit = new Blueprint();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : source.blocks().entrySet()) {
            BlockTypeId type = capital(block.getValue().type());
            if (block.getValue().facing().isPresent()) {
                refit.set(block.getKey(), type, block.getValue().facing().get());
            } else {
                refit.set(block.getKey(), type);
            }
        }
        return refit;
    }

    /**
     * @param type a block id
     * @return its capital twin, or itself when it has none
     */
    static BlockTypeId capital(BlockTypeId type) {
        return CAPITAL.getOrDefault(type, type);
    }

    private static Map<BlockTypeId, BlockTypeId> capitalTable() {
        Map<BlockTypeId, BlockTypeId> table = new LinkedHashMap<>();
        family(table, WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.BEAM_GRADES);
        family(table, WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.SPINAL_GRADES);
        family(table, WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.PHASER_ARRAY_GRADES);
        family(table, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, WeaponTypes.NULLSTAR_GRADES);
        family(table, WeaponTypes.FLAK_CANNON_BLOCK, WeaponTypes.FLAK_GRADES);
        family(table, LauncherTypes.LAUNCHER_MOUNT_BLOCK, LauncherTypes.GRADES);
        family(table, LauncherTypes.MAGAZINE_BLOCK, LauncherTypes.GRADES);
        family(table, PointDefenseTypes.MOUNT_BLOCK, PointDefenseTypes.GRADES);
        family(table, ShieldEmitterTypes.EMITTER_BLOCK, ShieldEmitterTypes.GRADES);
        family(table, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.GRADES);
        family(table, ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.GRADES);
        family(table, ThrusterTypes.LIFT_ENGINE_BLOCK, ThrusterTypes.GRADES);
        family(table, PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        family(table, PowerTypes.STORAGE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        family(table, SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.GRADES);
        family(table, SensorTypes.SURVEY_ARRAY_BLOCK, SensorTypes.GRADES);
        family(table, dev.voidcraft.domain.sensor.WarpScannerTypes.WARP_SCANNER_BLOCK,
                dev.voidcraft.domain.sensor.WarpScannerTypes.GRADES);
        family(table, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, AtmosphereTypes.LIFE_SUPPORT_GRADES);
        family(table, GravityGeneratorTypes.GENERATOR_BLOCK, GravityGeneratorTypes.GRADES);
        family(table, dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK,
                dev.voidcraft.domain.warp.WarpCoilTypes.GRADES);
        family(table, dev.voidcraft.domain.warp.WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        family(table, dev.voidcraft.domain.warp.WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        family(table, HullFieldTypes.EMITTER_BLOCK, HullFieldTypes.GRADES);
        family(table, CloakingDeviceTypes.DEVICE_BLOCK, CloakingDeviceTypes.GRADES);
        family(table, ComputerCoreTypes.CORE_BLOCK, ComputerCoreTypes.GRADES);
        family(table, TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES);
        // Hull skin: no grade, but a capital-equivalent block exists.
        table.put(EndeavourHull.HULL_PLATE, CAPITAL_HULL_PLATE);
        table.put(ScenarioHulls.PLATING, CAPITAL_HULL_PLATE);
        return Collections.unmodifiableMap(table);
    }

    /** Maps a family's light and standard blocks to its capital block, when the family has one. */
    private static void family(Map<BlockTypeId, BlockTypeId> table, BlockTypeId standard,
            Set<ComponentGrade> grades) {
        if (!grades.contains(ComponentGrade.CAPITAL)) {
            return;
        }
        BlockTypeId capital = GradedBlocks.variant(standard, ComponentGrade.CAPITAL);
        for (ComponentGrade grade : grades) {
            if (grade != ComponentGrade.CAPITAL) {
                table.put(GradedBlocks.variant(standard, grade), capital);
            }
        }
    }
}
