package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.ewar.EwarTypes;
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
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A whole-ship class refit of the {@link EndeavourHull Endeavour} (ADR-0174): Endeavour 2's approach
 * ({@link EndeavourTwoHull}), cell for cell and facing for facing, generalised to any target class and to every graded
 * family, so no family can be left behind the way Endeavour 2's table left her transporter and electronic warfare.
 *
 * <p>Every block of a graded family is replaced by that family's block in the target class, whatever class it was
 * placed in; her plating and hull plate become the target class's hull plate, any armour the target class's armour, and
 * her power trunk the target class's trunk (ADR-0174 D7), so a 131 kW strategic plant is carried by the trunk she
 * already has rather than by thousands of new conduit cells. Blocks with no class (consoles, doors, the airlock
 * controller, windows, ribs, wall panels, lamps, cameras, breakers) are unchanged, and so are the bridge, interior and
 * silhouette. {@code EndeavourRefitCoverageTest} checks that no graded block below the target class is left aboard.
 */
public final class EndeavourRefit {

    /**
     * Every graded family by its standard block and the classes it is built in. Drone bays are not blocks of a graded
     * family (and drones stay three-class, ADR-0174 D4); the computer core is standard-only.
     */
    static final Map<BlockTypeId, Set<ComponentGrade>> FAMILIES = families();

    private EndeavourRefit() {
    }

    /**
     * A copy of a blueprint with every graded block refitted to a class.
     *
     * @param source the blueprint to refit; unchanged
     * @param target the class to refit to
     * @return the refit
     */
    public static Blueprint refit(Blueprint source, ComponentGrade target) {
        Objects.requireNonNull(source, "source");
        Map<BlockTypeId, BlockTypeId> table = table(target);
        Blueprint refit = new Blueprint();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : source.blocks().entrySet()) {
            BlockTypeId type = table.getOrDefault(block.getValue().type(), block.getValue().type());
            if (block.getValue().facing().isPresent()) {
                refit.set(block.getKey(), type, block.getValue().facing().get());
            } else {
                refit.set(block.getKey(), type);
            }
        }
        return refit;
    }

    /**
     * Every block id a refit to a class replaces, mapped to what replaces it.
     *
     * @param target the class
     * @return an unmodifiable table
     */
    static Map<BlockTypeId, BlockTypeId> table(ComponentGrade target) {
        Objects.requireNonNull(target, "target");
        Map<BlockTypeId, BlockTypeId> table = new LinkedHashMap<>();
        for (Map.Entry<BlockTypeId, Set<ComponentGrade>> family : FAMILIES.entrySet()) {
            if (!family.getValue().contains(target)) {
                continue;
            }
            BlockTypeId to = GradedBlocks.variant(family.getKey(), target);
            for (ComponentGrade grade : family.getValue()) {
                BlockTypeId from = GradedBlocks.variant(family.getKey(), grade);
                if (!from.equals(to)) {
                    table.put(from, to);
                }
            }
        }
        BlockTypeId plate = hullPlate(target);
        BlockTypeId armour = armour(target);
        for (BlockTypeId skin : List.of(EndeavourHull.HULL_PLATE, ScenarioHulls.PLATING, CAPITAL_HULL_PLATE,
                SUPERCAPITAL_HULL_PLATE, STRATEGIC_HULL_PLATE)) {
            if (!skin.equals(plate)) {
                table.put(skin, plate);
            }
        }
        for (BlockTypeId belt : List.of(BELT_ARMOR, CAPITAL_ARMOR, SUPERCAPITAL_ARMOR, STRATEGIC_ARMOR)) {
            if (!belt.equals(armour)) {
                table.put(belt, armour);
            }
        }
        return Collections.unmodifiableMap(table);
    }

    /** The plain hull plate. */
    static final BlockTypeId HULL_PLATE = EndeavourHull.HULL_PLATE;
    /** The capital skin. */
    static final BlockTypeId CAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");
    /** ADR-0174's supercapital skin. */
    static final BlockTypeId SUPERCAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "supercapital_hull_plate");
    /** ADR-0174's strategic skin. */
    static final BlockTypeId STRATEGIC_HULL_PLATE = new BlockTypeId("voidcraft", "strategic_hull_plate");
    /** ADR-0054's belt armour. */
    static final BlockTypeId BELT_ARMOR = new BlockTypeId("voidcraft", "belt_armor");
    /** The capital armour belt. */
    static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    /** ADR-0174's supercapital armour. */
    static final BlockTypeId SUPERCAPITAL_ARMOR = new BlockTypeId("voidcraft", "supercapital_armor");
    /** ADR-0174's strategic armour. */
    static final BlockTypeId STRATEGIC_ARMOR = new BlockTypeId("voidcraft", "strategic_armor");

    /**
     * @param grade a class
     * @return the hull plate a hull of that class is skinned in
     */
    static BlockTypeId hullPlate(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT, STANDARD -> HULL_PLATE;
            case CAPITAL -> CAPITAL_HULL_PLATE;
            case SUPERCAPITAL -> SUPERCAPITAL_HULL_PLATE;
            case STRATEGIC -> STRATEGIC_HULL_PLATE;
        };
    }

    /**
     * @param grade a class
     * @return the armour a hull of that class is belted in
     */
    static BlockTypeId armour(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT, STANDARD -> BELT_ARMOR;
            case CAPITAL -> CAPITAL_ARMOR;
            case SUPERCAPITAL -> SUPERCAPITAL_ARMOR;
            case STRATEGIC -> STRATEGIC_ARMOR;
        };
    }

    private static Map<BlockTypeId, Set<ComponentGrade>> families() {
        Map<BlockTypeId, Set<ComponentGrade>> families = new LinkedHashMap<>();
        families.put(WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.BEAM_GRADES);
        families.put(WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.SPINAL_GRADES);
        families.put(WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.PHASER_ARRAY_GRADES);
        families.put(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, WeaponTypes.NULLSTAR_GRADES);
        families.put(WeaponTypes.FLAK_CANNON_BLOCK, WeaponTypes.FLAK_GRADES);
        families.put(LauncherTypes.LAUNCHER_MOUNT_BLOCK, LauncherTypes.GRADES);
        families.put(LauncherTypes.MAGAZINE_BLOCK, LauncherTypes.GRADES);
        families.put(PointDefenseTypes.MOUNT_BLOCK, PointDefenseTypes.GRADES);
        families.put(ShieldEmitterTypes.EMITTER_BLOCK, ShieldEmitterTypes.GRADES);
        families.put(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.LIFT_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(PowerTypes.STORAGE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(PowerTypes.CONDUIT_BLOCK, PowerTypes.TRUNK_GRADES);
        families.put(SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(SensorTypes.SURVEY_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(dev.voidcraft.domain.sensor.WarpScannerTypes.WARP_SCANNER_BLOCK,
                dev.voidcraft.domain.sensor.WarpScannerTypes.GRADES);
        families.put(EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.GRADES);
        families.put(EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.GRADES);
        families.put(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, AtmosphereTypes.LIFE_SUPPORT_GRADES);
        families.put(GravityGeneratorTypes.GENERATOR_BLOCK, GravityGeneratorTypes.GRADES);
        families.put(WarpCoilTypes.COIL_BLOCK, WarpCoilTypes.GRADES);
        families.put(dev.voidcraft.domain.warp.WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        families.put(dev.voidcraft.domain.warp.WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        families.put(HullFieldTypes.EMITTER_BLOCK, HullFieldTypes.GRADES);
        families.put(CloakingDeviceTypes.DEVICE_BLOCK, CloakingDeviceTypes.GRADES);
        families.put(TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES);
        families.put(TransporterTypes.CORE_BLOCK, TransporterTypes.CORE_GRADES);
        families.put(TransporterTypes.BUFFER_BLOCK, TransporterTypes.BUFFER_GRADES);
        families.put(TransporterTypes.INHIBITOR_BLOCK, TransporterTypes.INHIBITOR_GRADES);
        families.put(TransporterTypes.PROJECTOR_BLOCK, TransporterTypes.PROJECTOR_GRADES);
        return Collections.unmodifiableMap(families);
    }
}
