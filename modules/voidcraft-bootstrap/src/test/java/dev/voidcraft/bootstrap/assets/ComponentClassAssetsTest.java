package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereIds;
import dev.voidcraft.adapter.fabric.ewar.EwarIds;
import dev.voidcraft.adapter.fabric.gravity.GravityIds;
import dev.voidcraft.adapter.fabric.hull.HullIds;
import dev.voidcraft.adapter.fabric.launcher.LauncherIds;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseIds;
import dev.voidcraft.adapter.fabric.power.PowerIds;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionIds;
import dev.voidcraft.adapter.fabric.sensor.SensorIds;
import dev.voidcraft.adapter.fabric.shield.ShieldIds;
import dev.voidcraft.adapter.fabric.tractor.TractorIds;
import dev.voidcraft.adapter.fabric.weapon.WeaponIds;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.MaterialCatalog;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's class-variant blocks, joined end to end: the id the Fabric side registers, the id
 * the domain's discovery rule and material catalog look for, and the assets
 * {@code scripts/render-component-class-textures.py} wrote.
 *
 * <p>{@code ClientAssetCompletenessTest} proves every registered id has its assets. This proves the
 * other directions: every class variant the domain supports is registered under exactly the id
 * {@link GradedBlocks#variant} names, no class a family is not built in is registered, every variant
 * is priced like its standard block, and the script wrote assets for no class block the mod does
 * not register.
 */
class ComponentClassAssetsTest {

    private static final String NAMESPACE = "voidcraft";

    /** Every graded family: its standard block and the classes it is built in. */
    private static final Map<BlockTypeId, Set<ComponentGrade>> FAMILIES = families();

    /** The Fabric id classes that declare a class variant. */
    private static final List<Class<?>> ID_CLASSES = List.of(WeaponIds.class, LauncherIds.class,
            PointDefenseIds.class, PropulsionIds.class, PowerIds.class, ShieldIds.class, SensorIds.class,
            AtmosphereIds.class, EwarIds.class, HullIds.class, GravityIds.class, TractorIds.class,
            dev.voidcraft.adapter.fabric.defense.DefenseIds.class,
            dev.voidcraft.adapter.fabric.transporter.TransporterIds.class,
            dev.voidcraft.adapter.fabric.warp.WarpIds.class,
            dev.voidcraft.adapter.fabric.repair.RepairIds.class);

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
        families.put(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(ThrusterTypes.LIFT_ENGINE_BLOCK, ThrusterTypes.GRADES);
        families.put(PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(PowerTypes.STORAGE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
        families.put(ShieldEmitterTypes.EMITTER_BLOCK, ShieldEmitterTypes.GRADES);
        families.put(SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(SensorTypes.SURVEY_ARRAY_BLOCK, SensorTypes.GRADES);
        // Plan 8.4 and 8.10 (ADR-0184): the long-range array and the four survey instruments, in every class.
        families.put(SensorTypes.LONG_RANGE_ARRAY_BLOCK, SensorTypes.GRADES);
        for (var instrument : dev.voidcraft.domain.survey.SurveyInstrumentTypes.TYPES) {
            families.put(dev.voidcraft.domain.survey.SurveyInstrumentTypes.blockOf(instrument), ComponentGrade.all());
        }
        families.put(SensorTypes.FIRE_CONTROL_ARRAY_BLOCK, SensorTypes.GRADES);
        families.put(SensorTypes.STRUCTURAL_SCANNER_BLOCK, SensorTypes.GRADES);
        families.put(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, AtmosphereTypes.LIFE_SUPPORT_GRADES);
        families.put(EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.GRADES);
        families.put(EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.GRADES);
        families.put(GravityGeneratorTypes.GENERATOR_BLOCK, GravityGeneratorTypes.GRADES);
        families.put(dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK,
                dev.voidcraft.domain.warp.WarpCoilTypes.GRADES);
        // ADR-0185: the Transwarp and Riptide drive cores, in all five classes.
        families.put(dev.voidcraft.domain.warp.WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        families.put(dev.voidcraft.domain.warp.WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.GRADES);
        // ADR-0186: the warp scanner, in all five classes.
        families.put(dev.voidcraft.domain.sensor.WarpScannerTypes.WARP_SCANNER_BLOCK,
                dev.voidcraft.domain.sensor.WarpScannerTypes.GRADES);
        families.put(TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES);
        families.put(dev.voidcraft.domain.hullfield.HullFieldTypes.EMITTER_BLOCK,
                dev.voidcraft.domain.hullfield.HullFieldTypes.GRADES);
        families.put(dev.voidcraft.domain.hullfield.CloakingDeviceTypes.DEVICE_BLOCK,
                dev.voidcraft.domain.hullfield.CloakingDeviceTypes.GRADES);
        families.put(dev.voidcraft.domain.transporter.TransporterTypes.CORE_BLOCK,
                dev.voidcraft.domain.transporter.TransporterTypes.CORE_GRADES);
        families.put(dev.voidcraft.domain.transporter.TransporterTypes.BUFFER_BLOCK,
                dev.voidcraft.domain.transporter.TransporterTypes.BUFFER_GRADES);
        families.put(dev.voidcraft.domain.transporter.TransporterTypes.INHIBITOR_BLOCK,
                dev.voidcraft.domain.transporter.TransporterTypes.INHIBITOR_GRADES);
        families.put(dev.voidcraft.domain.transporter.TransporterTypes.PROJECTOR_BLOCK,
                dev.voidcraft.domain.transporter.TransporterTypes.PROJECTOR_GRADES);
        // ADR-0174 D7: the power trunk, built in standard, supercapital and strategic.
        families.put(PowerTypes.CONDUIT_BLOCK, PowerTypes.TRUNK_GRADES);
        return families;
    }

    @Test
    @DisplayName("the Fabric side registers exactly the class variants the domain supports, under their rule ids")
    void registeredVariantsAreExactlyTheSupportedOnes() {
        Set<String> registered = registeredPaths();
        Set<String> expectedVariants = new TreeSet<>();
        for (Map.Entry<BlockTypeId, Set<ComponentGrade>> family : FAMILIES.entrySet()) {
            assertTrue(registered.contains(family.getKey().path()), family.getKey() + " standard block");
            for (ComponentGrade grade : ComponentGrade.values()) {
                if (grade == ComponentGrade.STANDARD) {
                    continue;
                }
                String variant = GradedBlocks.variant(family.getKey(), grade).path();
                if (family.getValue().contains(grade)) {
                    expectedVariants.add(variant);
                } else {
                    assertFalse(registered.contains(variant),
                            variant + " is registered, but " + family.getKey() + " is not built in " + grade);
                }
            }
        }
        // Every class word, read by the one rule (ADR-0174 D3), not by two hard-coded suffixes.
        Set<String> declaredVariants = registered.stream()
                .filter(path -> ComponentGrade.ofVariantPath(path) != ComponentGrade.STANDARD)
                .filter(path -> !path.equals(HullIds.HULL_MARKING_LIGHT.getPath()))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(expectedVariants, declaredVariants);
        assertEquals(150, expectedVariants.size(), "thirty-four families in four classes (the warp coil, ADR-0171, "
                + "the Transwarp and Riptide cores, ADR-0185, the warp scanner, ADR-0186, and the seven sensors among "
                + "them); spinal mounts, gravity generators, "
                + "pattern buffers and projector tables in three; the power trunk in two (ADR-0174)");
    }

    @Test
    @DisplayName("every variant is discovered as its family's component and priced as its standard block is")
    void everyVariantIsDiscoveredAndPriced() {
        ComponentDiscoveryCatalog discovery = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(discovery);
        AtmosphereDiscoveryRules.registerInto(discovery);
        EwarDiscoveryRules.registerInto(discovery);
        ThrusterDiscoveryRules.registerInto(discovery);
        ShieldDiscoveryRules.registerInto(discovery);
        SensorDiscoveryRules.registerInto(discovery);
        dev.voidcraft.domain.survey.SurveyInstrumentTypes.registerDiscoveryInto(discovery);
        WeaponDiscoveryRules.registerInto(discovery);
        LauncherDiscoveryRules.registerInto(discovery);
        PointDefenseDiscoveryRules.registerInto(discovery);
        GravityGeneratorDiscoveryRules.registerInto(discovery);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerDiscoveryInto(discovery);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerDiscoveryInto(discovery);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerDiscoveryInto(discovery);
        TractorDiscoveryRules.registerInto(discovery);
        dev.voidcraft.domain.hullfield.HullFieldDiscoveryRules.registerInto(discovery);
        dev.voidcraft.domain.transporter.TransporterDiscoveryRules.registerInto(discovery);
        MaterialCatalog materials = ProductionMaterialCatalog.create();
        for (Map.Entry<BlockTypeId, Set<ComponentGrade>> family : FAMILIES.entrySet()) {
            BlockTypeId standard = family.getKey();
            ComponentDiscoveryCatalog.Entry standardEntry = discovery.find(standard).orElseThrow();
            for (ComponentGrade grade : ComponentGrade.values()) {
                BlockTypeId variant = GradedBlocks.variant(standard, grade);
                if (!family.getValue().contains(grade)) {
                    assertTrue(discovery.find(variant).isEmpty(), variant + " has a discovery rule");
                    continue;
                }
                assertEquals(standardEntry.componentType(), discovery.find(variant).orElseThrow().componentType(),
                        variant.toString());
                assertEquals(materials.profileOf(standard), materials.profileOf(variant),
                        variant + " is priced differently from " + standard);
            }
        }
        // Hull markings are paint, not a class: no rule reads either one, and both are hull plate.
        for (ResourceLocation marking : List.of(HullIds.HULL_MARKING, HullIds.HULL_MARKING_LIGHT)) {
            BlockTypeId block = new BlockTypeId(marking.getNamespace(), marking.getPath());
            assertTrue(discovery.find(block).isEmpty(), marking + " authors a component");
            assertEquals(materials.profileOf(new BlockTypeId(NAMESPACE, "hull_plate")), materials.profileOf(block));
        }
    }

    @Test
    @DisplayName("the texture script wrote assets for no class block the mod does not register")
    void noOrphanedVariantAssets() throws IOException, URISyntaxException {
        URL root = ComponentClassAssetsTest.class.getClassLoader().getResource("assets/" + NAMESPACE + "/blockstates");
        assertNotNull(root, "blockstates are on the test classpath");
        Set<String> registered = registeredPaths();
        try (Stream<Path> files = Files.list(Path.of(root.toURI()))) {
            List<String> orphans = files.map(path -> path.getFileName().toString())
                    .map(name -> name.substring(0, name.length() - ".json".length()))
                    .filter(path -> ComponentGrade.ofVariantPath(path) != ComponentGrade.STANDARD)
                    .filter(path -> !registered.contains(path))
                    .sorted()
                    .toList();
            assertEquals(List.of(), orphans);
        }
    }

    private static Set<String> registeredPaths() {
        Set<String> paths = new TreeSet<>();
        for (Class<?> idClass : ID_CLASSES) {
            for (Field field : idClass.getFields()) {
                if (field.getType() != ResourceLocation.class || !Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    ResourceLocation id = (ResourceLocation) field.get(null);
                    assertEquals(NAMESPACE, id.getNamespace(), idClass.getSimpleName() + "." + field.getName());
                    paths.add(id.getPath());
                } catch (IllegalAccessException e) {
                    throw new AssertionError(idClass.getSimpleName() + "." + field.getName(), e);
                }
            }
        }
        return paths;
    }
}
