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
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Endeavour 3: the original {@link EndeavourHull Endeavour} layout, with every graded block
 * refitted to STANDARD wherever that family has a standard variant. Weapons, magazines,
 * engines, shields, life support, sensors, ship systems and transporter machinery
 * are refitted without changing any cell or facing. Ungraded consoles, conduit, airlock,
 * windows and hull structure stay intact. Her four capital reactors share Endeavour 1's plant.
 */
public final class EndeavourThreeHull {

    /** Her picker and `/voidcraftdev ship spawn endeavour3` name. */
    public static final String SHIP_NAME = "Endeavour 3";

    /** Maps light and capital component blocks to their standard twins. */
    static final Map<BlockTypeId, BlockTypeId> STANDARD = standardTable();

    private EndeavourThreeHull() {
    }

    /** @return the Endeavour blueprint, completely refitted to STANDARD where possible */
    public static Blueprint blueprint() {
        Blueprint refit = standardRefit(EndeavourHull.blueprint());
        for (BlockCell core : EndeavourHull.WARP_CORE) {
            refit.set(core, EndeavourHull.CAPITAL_CORE);
        }
        return refit;
    }

    /** The refit leaves the source blueprint unmodified and preserves each placement's facing. */
    static Blueprint standardRefit(Blueprint source) {
        Blueprint refit = new Blueprint();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : source.blocks().entrySet()) {
            BlockTypeId type = standard(block.getValue().type());
            if (block.getValue().facing().isPresent()) {
                refit.set(block.getKey(), type, block.getValue().facing().get());
            } else {
                refit.set(block.getKey(), type);
            }
        }
        return refit;
    }

    /** @return the standard twin, or the original type when it has no standard twin */
    static BlockTypeId standard(BlockTypeId type) {
        return STANDARD.getOrDefault(type, type);
    }

    private static Map<BlockTypeId, BlockTypeId> standardTable() {
        Map<BlockTypeId, BlockTypeId> table = new LinkedHashMap<>();
        family(table, WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.BEAM_GRADES);
        family(table, WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.SPINAL_GRADES);
        family(table, WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.PHASER_ARRAY_GRADES);
        family(table, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, WeaponTypes.NULLSTAR_GRADES);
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
        family(table, TransporterTypes.CORE_BLOCK, TransporterTypes.CORE_GRADES);
        family(table, TransporterTypes.BUFFER_BLOCK, TransporterTypes.BUFFER_GRADES);
        family(table, TransporterTypes.INHIBITOR_BLOCK, TransporterTypes.INHIBITOR_GRADES);
        family(table, TransporterTypes.PROJECTOR_BLOCK, TransporterTypes.PROJECTOR_GRADES);
        // Endeavour's normal hull plating already is her standard hull skin.
        // Also allow a capital-refitted source blueprint to be restored to that skin.
        table.put(EndeavourTwoHull.CAPITAL_HULL_PLATE, EndeavourHull.HULL_PLATE);
        return Collections.unmodifiableMap(table);
    }

    /** Maps all nonstandard grades of a family to its standard block. */
    private static void family(Map<BlockTypeId, BlockTypeId> table, BlockTypeId base,
            Set<ComponentGrade> grades) {
        if (!grades.contains(ComponentGrade.STANDARD)) {
            return;
        }
        for (ComponentGrade grade : grades) {
            if (grade != ComponentGrade.STANDARD) {
                table.put(GradedBlocks.variant(base, grade), base);
            }
        }
    }
}
