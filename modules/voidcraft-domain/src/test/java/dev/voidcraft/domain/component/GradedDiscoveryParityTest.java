package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.LifeSupportExtension;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's acceptance that every block id that predates classes is STANDARD and authors exactly
 * what it authored before, through the production discovery catalog every rule class registers
 * into.
 *
 * <p>The expectations are literals — 250 kN, 1,024 W, 100/100, a torpedo magazine of four — not the
 * rule classes' own constants, which Issue #271 re-pointed at the model's class tables. A constant
 * that moved would move both sides of a comparison against itself; a literal does not.
 */
class GradedDiscoveryParityTest {

    private static final BlockCell CELL = new BlockCell(3, 4, 5);
    private static final ComponentHealth STANDARD_HEALTH = new ComponentHealth(100, 100);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    /** Every rule class the composition root registers, in one catalog. */
    static ComponentDiscoveryCatalog productionCatalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        ThrusterDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        AtmosphereDiscoveryRules.registerInto(catalog);
        WeaponDiscoveryRules.registerInto(catalog);
        LauncherDiscoveryRules.registerInto(catalog);
        PointDefenseDiscoveryRules.registerInto(catalog);
        SensorDiscoveryRules.registerInto(catalog);
        EwarDiscoveryRules.registerInto(catalog);
        HullCameraDiscoveryRules.registerInto(catalog);
        TractorDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    /** What a standard block authored before Issue #271, for one facing. */
    private record Expected(ComponentTypeId type, Function<Optional<BlockFacing>, Optional<ModelVector>> forward,
            Function<ModelVector, Optional<ComponentExtension>> extension) {
    }

    private static Map<BlockTypeId, Expected> standardBlocks() {
        Map<BlockTypeId, Expected> blocks = new LinkedHashMap<>();
        Function<Optional<BlockFacing>, Optional<ModelVector>> nozzle =
                facing -> facing.map(BlockFacingAxes::opposedShipLocalAxis);
        Function<Optional<BlockFacing>, Optional<ModelVector>> barrel =
                facing -> facing.map(BlockFacingAxes::shipLocalAxis);
        Function<Optional<BlockFacing>, Optional<ModelVector>> unoriented = facing -> Optional.of(UP);
        blocks.put(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, new Expected(ThrusterTypes.MANEUVERING_THRUSTER, nozzle,
                axis -> Optional.of(new ThrusterExtension(ThrusterTypes.MANEUVERING_THRUSTER, 250_000.0,
                        ActuatorControlState.ENABLED, 0.0, 0.0, Optional.empty()))));
        blocks.put(ThrusterTypes.MAIN_ENGINE_BLOCK, new Expected(ThrusterTypes.MAIN_ENGINE, nozzle,
                axis -> Optional.of(new ThrusterExtension(ThrusterTypes.MAIN_ENGINE, 2_500_000.0,
                        ActuatorControlState.ENABLED, 0.0, 0.0,
                        Optional.of(AlignmentConstraint.along(axis, Math.toRadians(15)))))));
        blocks.put(ThrusterTypes.LIFT_ENGINE_BLOCK, new Expected(ThrusterTypes.LIFT_ENGINE, nozzle,
                axis -> Optional.of(new ThrusterExtension(ThrusterTypes.LIFT_ENGINE, 2_500_000.0,
                        ActuatorControlState.ENABLED, 0.0, 0.0, Optional.empty()))));
        int frequency =
                (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;
        blocks.put(WeaponTypes.BEAM_MOUNT_BLOCK, new Expected(WeaponTypes.BEAM_MOUNT, barrel,
                axis -> Optional.of(new WeaponExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, frequency,
                        WeaponState.initial()))));
        blocks.put(WeaponTypes.SPINAL_MOUNT_BLOCK, new Expected(WeaponTypes.SPINAL_MOUNT, barrel,
                axis -> Optional.of(new WeaponExtension(WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, frequency,
                        WeaponState.initial()))));
        blocks.put(LauncherTypes.LAUNCHER_MOUNT_BLOCK, new Expected(LauncherTypes.LAUNCHER_MOUNT, barrel,
                axis -> Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        LauncherState.initial()))));
        blocks.put(LauncherTypes.MAGAZINE_BLOCK, new Expected(LauncherTypes.MAGAZINE, unoriented,
                axis -> Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.empty(),
                        MunitionKind.TORPEDO,
                        MagazineState.initial(new MagazineTuning(4, 200), MunitionKind.TORPEDO)))));
        blocks.put(PointDefenseTypes.MOUNT_BLOCK, new Expected(PointDefenseTypes.MOUNT, barrel,
                axis -> Optional.of(new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial()))));
        blocks.put(PowerTypes.REACTOR_CORE_BLOCK, new Expected(PowerTypes.GENERATOR, unoriented,
                axis -> Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 1024, 16, true))));
        // The one exception to "what it authored before": ADR-0016 Amendment 1 (PR #1065) resized every
        // battery to 100 ticks of its class's reactor core, so a standard one holds 1,024 W x 100 = 102,400
        // watt-ticks, not the 32 it authored before classes; a battery saved at 32 is read at the new size.
        blocks.put(PowerTypes.STORAGE_BLOCK, new Expected(PowerTypes.STORAGE, unoriented,
                axis -> Optional.of(new PowerLinkExtension(PowerTypes.STORAGE, 102_400, 16, true))));
        blocks.put(PowerTypes.GENERATOR_BLOCK, new Expected(PowerTypes.GENERATOR, unoriented,
                axis -> Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 64, 16, true))));
        blocks.put(PowerTypes.CONDUIT_BLOCK, new Expected(PowerTypes.CONDUIT, unoriented,
                axis -> Optional.of(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true))));
        blocks.put(ShieldEmitterTypes.EMITTER_BLOCK, new Expected(ShieldEmitterTypes.EMITTER, unoriented,
                axis -> Optional.empty()));
        blocks.put(SensorTypes.SEARCH_ARRAY_BLOCK, new Expected(SensorTypes.SEARCH_ARRAY, barrel,
                axis -> Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.ACTIVE))));
        blocks.put(SensorTypes.SURVEY_ARRAY_BLOCK, new Expected(SensorTypes.SURVEY_ARRAY, barrel,
                axis -> Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE))));
        blocks.put(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, new Expected(AtmosphereTypes.LIFE_SUPPORT, unoriented,
                axis -> Optional.of(new LifeSupportExtension(true))));
        blocks.put(EwarTypes.JAMMER_ARRAY_BLOCK, new Expected(EwarTypes.JAMMER_ARRAY, unoriented,
                axis -> Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.STANDBY))));
        blocks.put(EwarTypes.DECOY_LAUNCHER_BLOCK, new Expected(EwarTypes.DECOY_LAUNCHER, unoriented,
                axis -> Optional.of(new EwarExtension(EwarTypes.DECOY_LAUNCHER, EwarMode.STANDBY))));
        blocks.put(TractorTypes.EMITTER_BLOCK, new Expected(TractorTypes.EMITTER, barrel,
                axis -> Optional.of(new dev.voidcraft.model.tractor.TractorEmitterExtension(
                        TractorTypes.EMITTER, 1000, 0, false))));
        return blocks;
    }

    private static List<Optional<BlockFacing>> facings() {
        List<Optional<BlockFacing>> facings = new ArrayList<>();
        facings.add(Optional.empty());
        for (BlockFacing facing : BlockFacing.values()) {
            facings.add(Optional.of(facing));
        }
        return facings;
    }

    @Test
    @DisplayName("every standard block id authors exactly the STANDARD record it authored before classes")
    void everyStandardBlockAuthorsWhatItDidBefore() {
        ComponentDiscoveryCatalog catalog = productionCatalog();
        for (Map.Entry<BlockTypeId, Expected> block : standardBlocks().entrySet()) {
            ComponentDiscoveryCatalog.Entry entry = catalog.find(block.getKey()).orElseThrow(
                    () -> new AssertionError(block.getKey() + " has no rule"));
            Expected expected = block.getValue();
            assertEquals(expected.type(), entry.componentType(), block.getKey().toString());
            for (Optional<BlockFacing> facing : facings()) {
                Optional<DiscoveredComponent> authored =
                        entry.rule().discover(new BlockSample(CELL, block.getKey(), true, facing));
                Optional<ModelVector> forward = expected.forward().apply(facing);
                if (forward.isEmpty()) {
                    assertTrue(authored.isEmpty(), block.getKey() + " must still refuse a sample with no facing");
                    continue;
                }
                DiscoveredComponent want = new DiscoveredComponent(expected.type(),
                        new ComponentPlacement(CELL, forward.get()), STANDARD_HEALTH,
                        ComponentOperatingState.OPERATIONAL, expected.extension().apply(forward.get()));
                assertEquals(Optional.of(want), authored, block.getKey() + " " + facing);
                assertEquals(ComponentGrade.STANDARD, authored.get().grade());
            }
        }
    }

    @Test
    @DisplayName("every class variant authors the same type and placement, in its class, at its class's health")
    void everyVariantAuthorsItsClass() {
        ComponentDiscoveryCatalog catalog = productionCatalog();
        Map<BlockTypeId, java.util.Set<ComponentGrade>> families = new LinkedHashMap<>();
        families.put(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.LIFT_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.BEAM_GRADES);
        families.put(WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.SPINAL_GRADES);
        families.put(WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.PHASER_ARRAY_GRADES);
        families.put(LauncherTypes.LAUNCHER_MOUNT_BLOCK, LauncherTypes.GRADES);
        families.put(LauncherTypes.MAGAZINE_BLOCK, LauncherTypes.GRADES);
        families.put(PointDefenseTypes.MOUNT_BLOCK, PointDefenseTypes.GRADES);
        families.put(PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(PowerTypes.STORAGE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(ShieldEmitterTypes.EMITTER_BLOCK, ShieldEmitterTypes.GRADES);
        families.put(SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(SensorTypes.SURVEY_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, AtmosphereTypes.LIFE_SUPPORT_GRADES);
        families.put(EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.GRADES);
        families.put(EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.GRADES);
        families.put(TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES);
        int variants = 0;
        for (Map.Entry<BlockTypeId, java.util.Set<ComponentGrade>> family : families.entrySet()) {
            BlockSample standardSample = BlockSample.oriented(CELL, family.getKey(), true, BlockFacing.EAST);
            DiscoveredComponent standard =
                    catalog.find(family.getKey()).orElseThrow().rule().discover(standardSample).orElseThrow();
            for (ComponentGrade grade : family.getValue()) {
                if (grade == ComponentGrade.STANDARD) {
                    continue;
                }
                BlockTypeId variant = GradedBlocks.variant(family.getKey(), grade);
                ComponentDiscoveryCatalog.Entry entry = catalog.find(variant).orElseThrow(
                        () -> new AssertionError(variant + " has no rule"));
                assertEquals(standard.typeId(), entry.componentType(), variant.toString());
                DiscoveredComponent authored = entry.rule()
                        .discover(BlockSample.oriented(CELL, variant, true, BlockFacing.EAST)).orElseThrow();
                assertEquals(grade, authored.grade(), variant.toString());
                assertEquals(grade.freshHealth(), authored.health(), variant.toString());
                assertEquals(standard.placement(), authored.placement(), variant.toString());
                assertEquals(standard.typeId(), authored.typeId(), variant.toString());
                assertEquals(catalog.topicsFor(standard.typeId()), catalog.topicsFor(authored.typeId()));
                variants++;
            }
        }
        // Seventeen families (the tractor emitter joined in ADR-0081), sixteen with a light class (no
        // light spinal mount), seventeen with a capital one; ADR-0174 adds a supercapital and a strategic
        // class to all seventeen (34) and to the power trunk (2).
        assertEquals(71, variants, "seventeen families in up to four classes, and the trunk in two");
        assertTrue(catalog.find(GradedBlocks.variant(WeaponTypes.SPINAL_MOUNT_BLOCK, ComponentGrade.LIGHT)).isEmpty(),
                "a light spinal mount block would author a class the spinal type refuses");
    }

    @Test
    @DisplayName("light and capital variants author their class's ratings into the extension")
    void variantsAuthorTheirClassRatings() {
        ComponentDiscoveryCatalog catalog = productionCatalog();
        assertEquals(100_000.0, thrust(catalog, "thruster_light"));
        assertEquals(4_000_000.0, thrust(catalog, "thruster_capital"));
        assertEquals(1_000_000.0, thrust(catalog, "main_engine_light"));
        assertEquals(40_000_000.0, thrust(catalog, "main_engine_capital"));
        assertEquals(1_000_000.0, thrust(catalog, "lift_engine_light"));
        assertEquals(40_000_000.0, thrust(catalog, "lift_engine_capital"));
        assertEquals(384, declared(catalog, "reactor_core_light"));
        assertEquals(4096, declared(catalog, "reactor_core_capital"));
        // ADR-0016 Amendment 1: a battery holds 100 ticks of its own class's reactor core (384 W light,
        // 4,096 W capital), so each class's battery keeps its class's ratio to that class's core.
        assertEquals(38_400, declared(catalog, "power_storage_light"));
        assertEquals(409_600, declared(catalog, "power_storage_capital"));
        assertEquals(100 * declared(catalog, "reactor_core_light"), declared(catalog, "power_storage_light"));
        assertEquals(100 * declared(catalog, "reactor_core_capital"), declared(catalog, "power_storage_capital"));
        assertEquals(MunitionKind.MISSILE,
                ((LauncherExtension) extension(catalog, "launcher_mount_light")).chamberedKind());
        assertEquals(MunitionKind.TORPEDO,
                ((LauncherExtension) extension(catalog, "launcher_mount_capital")).chamberedKind());
        MagazineExtension lightMagazine = (MagazineExtension) extension(catalog, "launcher_magazine_light");
        assertEquals(MunitionKind.MISSILE, lightMagazine.loadedKind());
        assertEquals(6, lightMagazine.state().roundsLoaded(), "a full light missile magazine holds six");
        MagazineExtension capitalMagazine = (MagazineExtension) extension(catalog, "launcher_magazine_capital");
        assertEquals(6, capitalMagazine.state().roundsLoaded(), "a full capital torpedo magazine holds six");
    }

    private static ComponentExtension extension(ComponentDiscoveryCatalog catalog, String path) {
        BlockTypeId block = new BlockTypeId("voidcraft", path);
        return catalog.find(block).orElseThrow().rule()
                .discover(BlockSample.oriented(CELL, block, true, BlockFacing.NORTH))
                .orElseThrow().extension().orElseThrow();
    }

    private static double thrust(ComponentDiscoveryCatalog catalog, String path) {
        return ((ThrusterExtension) extension(catalog, path)).maxThrustNewtons();
    }

    private static int declared(ComponentDiscoveryCatalog catalog, String path) {
        return ((PowerLinkExtension) extension(catalog, path)).declaredCapacity();
    }
}
