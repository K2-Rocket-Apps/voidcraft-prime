package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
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
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.HullFieldTuning;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.shield.ShieldEmitterSupport;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * USS Endeavour 4 and 5 (ADR-0174): the Endeavour block for block, every graded system in her class, and a plant that
 * really carries what she fits.
 */
class EndeavourRefitTest {

    private static Blueprint blueprintOf(ComponentGrade grade) {
        return switch (grade) {
            case SUPERCAPITAL -> EndeavourFourHull.blueprint();
            case STRATEGIC -> EndeavourFiveHull.blueprint();
            default -> throw new IllegalArgumentException(grade.toString());
        };
    }

    @ParameterizedTest
    @EnumSource(value = ComponentGrade.class, names = {"SUPERCAPITAL", "STRATEGIC"})
    void sameHullBridgeAndFacingsAsTheEndeavour(ComponentGrade grade) {
        Blueprint original = EndeavourHull.blueprint();
        Blueprint refit = blueprintOf(grade);
        assertEquals(original.blocks().keySet(), refit.blocks().keySet(), "every cell, no more and no fewer");
        for (Map.Entry<BlockCell, Blueprint.Placement> block : original.blocks().entrySet()) {
            assertEquals(block.getValue().facing(), refit.blocks().get(block.getKey()).facing(),
                    "facing at " + block.getKey());
        }
        assertTrue(refit.size() <= PlanetTransfer.MAX_HULL_BLOCKS, "she still crosses to a planet (ADR-0170 A1)");
    }

    /**
     * The coverage check the refit stands on: built from the production discovery rules, not from the refit's own
     * table, so a family the refit forgot fails here. A block is behind if the catalog discovers a variant of its
     * family in the target class and the block is not that variant.
     */
    @ParameterizedTest
    @EnumSource(value = ComponentGrade.class, names = {"SUPERCAPITAL", "STRATEGIC"})
    void noGradedBlockIsLeftBelowHerClass(ComponentGrade grade) {
        ComponentDiscoveryCatalog catalog = productionCatalog();
        List<String> behind = new ArrayList<>();
        int graded = 0;
        for (Map.Entry<BlockCell, Blueprint.Placement> block : blueprintOf(grade).blocks().entrySet()) {
            BlockTypeId type = block.getValue().type();
            BlockTypeId standard = standardOf(type);
            BlockTypeId inClass = GradedBlocks.variant(standard, grade);
            if (catalog.find(inClass).isEmpty()) {
                continue;
            }
            graded++;
            if (!type.equals(inClass)) {
                behind.add(block.getKey() + " " + type);
            }
        }
        assertTrue(behind.isEmpty(), grade + " refit left graded blocks behind: " + behind);
        assertTrue(graded > 100, "she carries her whole fit, was " + graded);
    }

    @ParameterizedTest
    @EnumSource(value = ComponentGrade.class, names = {"SUPERCAPITAL", "STRATEGIC"})
    void herHeadlineSystemsAreInHerClass(ComponentGrade grade) {
        Blueprint refit = blueprintOf(grade);
        assertEquals(GradedBlocks.variant(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, grade),
                refit.blocks().get(EndeavourHull.NULLSTAR).type());
        assertEquals(GradedBlocks.variant(ShieldEmitterTypes.EMITTER_BLOCK, grade),
                refit.blocks().get(EndeavourHull.FORWARD_EMITTER).type());
        for (BlockCell emitter : EndeavourHull.HULL_FIELD_EMITTERS) {
            assertEquals(GradedBlocks.variant(HullFieldTypes.EMITTER_BLOCK, grade), refit.blocks().get(emitter).type());
        }
        assertEquals(GradedBlocks.variant(CloakingDeviceTypes.DEVICE_BLOCK, grade),
                refit.blocks().get(EndeavourHull.CLOAKING_DEVICE).type());
        for (BlockCell core : EndeavourHull.WARP_CORE) {
            assertEquals(GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, grade), refit.blocks().get(core).type());
        }
        assertEquals(GradedBlocks.variant(TransporterTypes.CORE_BLOCK, grade),
                refit.blocks().get(EndeavourHull.TRANSPORTER_CORE).type(), "Endeavour 2's table missed this one");
        assertEquals(GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, grade),
                refit.blocks().get(EndeavourHull.FLAK).type(), "Endeavour 3's table missed this one");
        assertEquals(GradedBlocks.variant(SensorTypes.SURVEY_ARRAY_BLOCK, grade),
                refit.blocks().get(EndeavourHull.SURVEY_ARRAY).type());
        assertEquals(GradedBlocks.variant(TractorTypes.EMITTER_BLOCK, grade),
                refit.blocks().get(EndeavourHull.LIGHT_TRACTOR).type());
        assertTrue(refit.blocks().values().stream().noneMatch(p -> p.type().equals(PowerTypes.CONDUIT_BLOCK)),
                "her whole trunk is " + grade);
        assertTrue(refit.blocks().values().stream().anyMatch(p -> p.type().equals(EndeavourRefit.hullPlate(grade))),
                "her skin is " + grade + " hull plate");
    }

    @ParameterizedTest
    @EnumSource(value = ComponentGrade.class, names = {"SUPERCAPITAL", "STRATEGIC"})
    void theRefitTouchesNoOtherEndeavour(ComponentGrade grade) {
        // Built, not cached: refitting must not mutate the source blueprint.
        Blueprint before = EndeavourHull.blueprint();
        EndeavourRefit.refit(before, grade);
        assertEquals(EndeavourHull.blueprint().blocks(), before.blocks());
    }

    /**
     * Her plant is real (ADR-0174): her cores' coolable line carries every load she can draw at once — every gun
     * charging, every shield face recharging, both hull fields restoring, every engine and thruster at full, her
     * launcher, point defense, sensors and life support — and her trunk's rating carries her cores' line, so nothing
     * trips and nothing starves at full combat load. The loads are read from the same tuning the server runs.
     */
    @ParameterizedTest
    @EnumSource(value = ComponentGrade.class, names = {"SUPERCAPITAL", "STRATEGIC"})
    void herPlantCarriesHerWholeCombatLoad(ComponentGrade grade) {
        Blueprint refit = blueprintOf(grade);
        Map<BlockTypeId, Long> counts = new java.util.HashMap<>();
        refit.blocks().values().forEach(p -> counts.merge(p.type(), 1L, Long::sum));
        ReactorTuning reactors = ReactorTuning.defaults();
        long cores = count(counts, PowerTypes.REACTOR_CORE_BLOCK, grade);
        long coolable = cores * reactors.profileFor(PowerBlockRatings.reactorCoreWatts(grade), grade).coolableWatts();

        long load = 0;
        for (WeaponKind kind : WeaponKind.values()) {
            BlockTypeId block = switch (kind) {
                case BEAM -> WeaponTypes.BEAM_MOUNT_BLOCK;
                case SPINAL -> WeaponTypes.SPINAL_MOUNT_BLOCK;
                case PHASER_ARRAY -> WeaponTypes.PHASER_ARRAY_BLOCK;
                case NULLSTAR -> WeaponTypes.NULLSTAR_LAUNCHER_BLOCK;
                case FLAK -> WeaponTypes.FLAK_CANNON_BLOCK;
            };
            load += count(counts, block, grade) * WeaponTuning.forKind(kind, grade).chargeRateWattsPerTick();
        }
        ShieldTuning shields = ShieldTuning.defaults();
        load += count(counts, ShieldEmitterTypes.EMITTER_BLOCK, grade) * (long) shields.perEmitterRechargeWatts()
                * ShieldEmitterSupport.rechargeWeightPermille(grade) / 1000L;
        HullFieldTuning fields = HullFieldTuning.forGrade(grade);
        load += count(counts, HullFieldTypes.EMITTER_BLOCK, grade) * (long) (fields.holdWatts() + fields.regenWatts());
        load += count(counts, CloakingDeviceTypes.DEVICE_BLOCK, grade)
                * (long) dev.voidcraft.model.hullfield.CloakTuning.forGrade(grade).cloakWatts() / 4;
        load += count(counts, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, grade)
                * ThrusterRatings.demandWatts(ThrusterRatings.Family.MANEUVERING_THRUSTER, grade);
        load += (count(counts, ThrusterTypes.MAIN_ENGINE_BLOCK, grade) + count(counts, ThrusterTypes.LIFT_ENGINE_BLOCK,
                grade)) * ThrusterRatings.demandWatts(ThrusterRatings.Family.MAIN_ENGINE, grade);
        load += count(counts, LauncherTypes.LAUNCHER_MOUNT_BLOCK, grade)
                * LauncherTuning.forKind(MunitionKind.TORPEDO, grade).launchPowerWatts();
        load += count(counts, PointDefenseTypes.MOUNT_BLOCK, grade) * PointDefenseTuning.forGrade(grade)
                .engagementPowerWatts() / PointDefenseTuning.forGrade(grade).cooldownTicks();
        load += count(counts, SensorTypes.SEARCH_ARRAY_BLOCK, grade)
                * SensorTypes.SEARCH_TUNING.inClass(grade).powerDrawWatts();
        load += count(counts, SensorTypes.SURVEY_ARRAY_BLOCK, grade)
                * SensorTypes.SURVEY_TUNING.inClass(grade).powerDrawWatts();
        load += count(counts, EwarTypes.JAMMER_ARRAY_BLOCK, grade)
                * EwarTypes.JAMMER_TUNING.inClass(grade).powerDrawWatts();
        load += count(counts, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, grade)
                * dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(
                        dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults(), grade);
        load += count(counts, TractorTypes.EMITTER_BLOCK, grade)
                * dev.voidcraft.model.tractor.TractorPowerHeatMath.demandWatts(
                        dev.voidcraft.model.tractor.TractorTuning.forGrade(grade), 1000,
                        dev.voidcraft.model.tractor.TractorTuning.forGrade(grade).rangeMetres());

        assertEquals(EndeavourHull.WARP_CORE.size(), cores, "her warp core, every cell of it");
        assertTrue(load > 0);
        assertTrue(load <= coolable, grade + " full combat load " + load + " W against a coolable plant of "
                + coolable + " W");

        long trunkCells = count(counts, PowerTypes.CONDUIT_BLOCK, grade);
        long rating = trunkCells * (reactors.conduitRatingWatts() + PowerBlockRatings.conduitRatingBonusWatts(grade))
                + counts.getOrDefault(PowerTypes.BREAKER_BLOCK, 0L) * reactors.breakerRatingWatts();
        assertTrue(rating >= coolable, grade + " trunk rated " + rating + " W carries the plant's " + coolable + " W");
    }

    private static long count(Map<BlockTypeId, Long> counts, BlockTypeId standard, ComponentGrade grade) {
        return counts.getOrDefault(GradedBlocks.variant(standard, grade), 0L);
    }

    private static BlockTypeId standardOf(BlockTypeId type) {
        ComponentGrade named = ComponentGrade.ofVariantPath(type.path());
        if (named == ComponentGrade.STANDARD) {
            return type;
        }
        String path = type.path();
        return new BlockTypeId(type.namespace(), path.substring(0, path.length() - named.id().length() - 1));
    }

    private static ComponentDiscoveryCatalog productionCatalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        AtmosphereDiscoveryRules.registerInto(catalog);
        EwarDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.computer.ComputerCoreDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.hullfield.HullFieldDiscoveryRules.registerInto(catalog);
        ThrusterDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        SensorDiscoveryRules.registerInto(catalog);
        WeaponDiscoveryRules.registerInto(catalog);
        LauncherDiscoveryRules.registerInto(catalog);
        PointDefenseDiscoveryRules.registerInto(catalog);
        TractorDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.transporter.TransporterDiscoveryRules.registerInto(catalog);
        return catalog;
    }
}
