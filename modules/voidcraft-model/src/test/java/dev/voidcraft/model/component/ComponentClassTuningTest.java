package dev.voidcraft.model.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's per-class tuning. Every STANDARD lookup is proved to be the exact object or value
 * the class-less lookup returned, so no standard component's behaviour moves; every LIGHT and
 * CAPITAL number is pinned to the table in {@code docs/component-classes.md}.
 */
class ComponentClassTuningTest {

    @Test
    @DisplayName("standard weapon tuning is exactly the class-less tuning, for both kinds")
    void standardWeaponsAreUnchanged() {
        for (WeaponKind kind : WeaponKind.values()) {
            assertEquals(WeaponTuning.forKind(kind), WeaponTuning.forKind(kind, ComponentGrade.STANDARD), kind.name());
        }
    }

    @Test
    @DisplayName("light and capital beams carry the issue's numbers; a capital spinal is heavier; no light spinal")
    void weaponClasses() {
        WeaponTuning light = WeaponTuning.forKind(WeaponKind.BEAM, ComponentGrade.LIGHT);
        assertEquals(600, light.capacitorCapacity());
        assertEquals(120, light.chargeRateWattsPerTick());
        assertEquals(150, light.shotEnergyCost());
        assertEquals(96, light.maxRangeCells());
        assertEquals(WeaponTuning.beamDefaults().cooldownTicks(), light.cooldownTicks());
        assertEquals(WeaponTuning.beamDefaults().arcToleranceMilliDegrees(), light.arcToleranceMilliDegrees());

        WeaponTuning capital = WeaponTuning.forKind(WeaponKind.BEAM, ComponentGrade.CAPITAL);
        assertEquals(2500, capital.capacitorCapacity());
        assertEquals(500, capital.chargeRateWattsPerTick());
        assertEquals(625, capital.shotEnergyCost());
        assertEquals(24, capital.cooldownTicks());
        assertEquals(80, capital.heatPerShot());
        assertEquals(3, capital.passiveCoolingPerTick());
        assertEquals(150, capital.warningHeat());
        assertEquals(240, capital.trippingHeat());
        assertEquals(330, capital.damagingHeat());
        assertEquals(WeaponTuning.CAPITAL_REACH_CELLS, capital.maxRangeCells());
        assertEquals(480, capital.maxRangeCells(), "ADR-0095 D8: most of a capital hull's own length");
        assertEquals(8000, capital.arcToleranceMilliDegrees());

        WeaponTuning spinal = WeaponTuning.forKind(WeaponKind.SPINAL, ComponentGrade.CAPITAL);
        assertEquals(12000, spinal.capacitorCapacity());
        assertEquals(1200, spinal.chargeRateWattsPerTick());
        assertEquals(12000, spinal.shotEnergyCost());
        assertEquals(140, spinal.cooldownTicks());
        assertEquals(600, spinal.heatPerShot());
        assertEquals(6, spinal.passiveCoolingPerTick());
        assertEquals(800, spinal.maxRangeCells());
        assertEquals(0, spinal.arcToleranceMilliDegrees(), "a spinal mount still fires dead ahead");
        assertTrue(spinal.heatPerShot() < spinal.warningHeat(),
                "one capital spinal shot must not read as an alarm on its own");

        assertFalse(WeaponTuning.supports(WeaponKind.SPINAL, ComponentGrade.LIGHT));
        assertThrows(IllegalArgumentException.class,
                () -> WeaponTuning.forKind(WeaponKind.SPINAL, ComponentGrade.LIGHT));
    }

    @Test
    @DisplayName("a light launcher is a 120 W missile rack, a capital one a 900 W heavy torpedo tube")
    void launcherClasses() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertFalse(LauncherTuning.chambers(MunitionKind.NULLSTAR, grade), "a Nullstar is a weapon mount's");
        }
        for (MunitionKind kind : new MunitionKind[] {MunitionKind.TORPEDO, MunitionKind.MISSILE}) {
            assertTrue(LauncherTuning.chambers(kind, ComponentGrade.STANDARD));
            assertEquals(LauncherTuning.forKind(kind), LauncherTuning.forKind(kind, ComponentGrade.STANDARD));
        }
        assertTrue(LauncherTuning.chambers(MunitionKind.MISSILE, ComponentGrade.LIGHT));
        assertFalse(LauncherTuning.chambers(MunitionKind.TORPEDO, ComponentGrade.LIGHT));
        assertTrue(LauncherTuning.chambers(MunitionKind.TORPEDO, ComponentGrade.CAPITAL));
        assertFalse(LauncherTuning.chambers(MunitionKind.MISSILE, ComponentGrade.CAPITAL));
        assertEquals(120, LauncherTuning.forKind(MunitionKind.MISSILE, ComponentGrade.LIGHT).launchPowerWatts());
        assertEquals(900, LauncherTuning.forKind(MunitionKind.TORPEDO, ComponentGrade.CAPITAL).launchPowerWatts());
        assertThrows(IllegalArgumentException.class,
                () -> LauncherTuning.forKind(MunitionKind.TORPEDO, ComponentGrade.LIGHT));
        assertThrows(IllegalArgumentException.class,
                () -> LauncherTuning.forKind(MunitionKind.MISSILE, ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("magazines hold half or half again as many rounds, and a capital one racks faster")
    void magazineClasses() {
        assertThrows(IllegalArgumentException.class, () -> MagazineTuning.forKind(MunitionKind.NULLSTAR));
        for (MunitionKind kind : new MunitionKind[] {MunitionKind.TORPEDO, MunitionKind.MISSILE}) {
            assertEquals(MagazineTuning.forKind(kind), MagazineTuning.forKind(kind, ComponentGrade.STANDARD));
        }
        assertEquals(new MagazineTuning(2, 200), MagazineTuning.forKind(MunitionKind.TORPEDO, ComponentGrade.LIGHT));
        assertEquals(new MagazineTuning(6, 60), MagazineTuning.forKind(MunitionKind.MISSILE, ComponentGrade.LIGHT));
        assertEquals(new MagazineTuning(6, 160), MagazineTuning.forKind(MunitionKind.TORPEDO, ComponentGrade.CAPITAL));
        assertEquals(new MagazineTuning(18, 48), MagazineTuning.forKind(MunitionKind.MISSILE, ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("the heavy torpedo is a bigger warhead that every shipped damage ceiling still admits")
    void heavyTorpedoFitsTheDamageCeilings() {
        WarheadSpec heavy = WarheadSpec.heavyTorpedoDefaults();
        WarheadSpec torpedo = WarheadSpec.torpedoDefaults();
        assertTrue(heavy.energy() > torpedo.energy());
        assertTrue(heavy.blastRadiusCells() > torpedo.blastRadiusCells());
        assertTrue(heavy.energy() <= MaterialProfile.MAX_ENERGY);
        assertTrue(heavy.blastRadiusCells() <= DamageConfig.RADIUS_CEILING);
        for (DamageTier tier : DamageTier.values()) {
            DamageConfig config = DamageConfig.defaults(tier);
            assertTrue(heavy.blastRadiusCells() <= config.maxBlastRadiusCells(), tier.name());
            // A radius-r ball's cell count: every cell a full-radius blast could sample.
            int r = heavy.blastRadiusCells();
            int ball = 0;
            for (int x = -r; x <= r; x++) {
                for (int y = -r; y <= r; y++) {
                    for (int z = -r; z <= r; z++) {
                        if (x * x + y * y + z * z <= r * r) {
                            ball++;
                        }
                    }
                }
            }
            assertTrue(ball <= config.maxScanCellsPerHit(), tier + ": " + ball + " cells");
        }
        assertEquals(heavy, ProjectileTuning.launchedBy(MunitionKind.TORPEDO, ComponentGrade.CAPITAL).warhead());
        assertEquals(ProjectileTuning.torpedoDefaults(),
                ProjectileTuning.launchedBy(MunitionKind.TORPEDO, ComponentGrade.STANDARD));
        assertEquals(ProjectileTuning.missileDefaults(),
                ProjectileTuning.launchedBy(MunitionKind.MISSILE, ComponentGrade.LIGHT));
        assertEquals(ProjectileTuning.torpedoDefaults().propulsion(),
                ProjectileTuning.heavyTorpedoDefaults().propulsion(), "a heavy torpedo flies like a torpedo");
    }

    @Test
    @DisplayName("point defense: standard unchanged, light a 60 degree automatic-only mount, capital 90 degrees")
    void pointDefenseClasses() {
        assertEquals(PointDefenseTuning.defaults(), PointDefenseTuning.forGrade(ComponentGrade.STANDARD));
        PointDefenseTuning light = PointDefenseTuning.forGrade(ComponentGrade.LIGHT);
        PointDefenseTuning capital = PointDefenseTuning.forGrade(ComponentGrade.CAPITAL);
        assertEquals(60_000, light.fieldOfFireMilliDegrees());
        assertEquals(90_000, capital.fieldOfFireMilliDegrees());
        int standardCycle = PointDefenseTuning.defaults().cooldownTicks();
        // Rate of fire is the reciprocal of the cycle: 0.6 and 1.8 times the standard's, rounded to
        // whole ticks.
        assertEquals(Math.round(standardCycle / 0.6), light.cooldownTicks());
        assertEquals(Math.round(standardCycle / 1.8), capital.cooldownTicks());
        // The capital mount's extra cooling keeps its net heating per tick at the standard's.
        PointDefenseTuning standard = PointDefenseTuning.defaults();
        double standardNet = (double) standard.heatPerEngagement() / standard.cooldownTicks()
                - standard.passiveCoolingPerTick();
        double capitalNet = (double) capital.heatPerEngagement() / capital.cooldownTicks()
                - capital.passiveCoolingPerTick();
        assertTrue(capitalNet <= standardNet, capitalNet + " > " + standardNet);
        for (PointDefenseMode mode : PointDefenseMode.values()) {
            assertTrue(PointDefenseTuning.modeSupported(mode, ComponentGrade.STANDARD));
            assertTrue(PointDefenseTuning.modeSupported(mode, ComponentGrade.CAPITAL));
        }
        assertFalse(PointDefenseTuning.modeSupported(PointDefenseMode.MANUAL, ComponentGrade.LIGHT));
        assertTrue(PointDefenseTuning.modeSupported(PointDefenseMode.AUTO, ComponentGrade.LIGHT));
        assertTrue(PointDefenseTuning.modeSupported(PointDefenseMode.OFF, ComponentGrade.LIGHT));
    }

    @Test
    @DisplayName("actuators: 100 kN / 250 kN / 4 MN thrusters, 1 / 2.5 / 40 MN engines, and their draws")
    void actuatorClasses() {
        ThrusterRatings.Family thruster = ThrusterRatings.Family.MANEUVERING_THRUSTER;
        assertEquals(100_000.0, ThrusterRatings.maxThrustNewtons(thruster, ComponentGrade.LIGHT));
        assertEquals(250_000.0, ThrusterRatings.maxThrustNewtons(thruster, ComponentGrade.STANDARD));
        assertEquals(4_000_000.0, ThrusterRatings.maxThrustNewtons(thruster, ComponentGrade.CAPITAL));
        assertEquals(4, ThrusterRatings.demandWatts(thruster, ComponentGrade.LIGHT));
        assertEquals(8, ThrusterRatings.demandWatts(thruster, ComponentGrade.STANDARD));
        assertEquals(32, ThrusterRatings.demandWatts(thruster, ComponentGrade.CAPITAL));
        for (ThrusterRatings.Family engine
                : new ThrusterRatings.Family[] {
                    ThrusterRatings.Family.MAIN_ENGINE, ThrusterRatings.Family.LIFT_ENGINE}) {
            double standard = ThrusterRatings.maxThrustNewtons(engine, ComponentGrade.STANDARD);
            assertEquals(2_500_000.0, standard);
            assertEquals(standard * 0.4, ThrusterRatings.maxThrustNewtons(engine, ComponentGrade.LIGHT), 1e-6);
            assertEquals(standard * 16, ThrusterRatings.maxThrustNewtons(engine, ComponentGrade.CAPITAL), 1e-6);
            assertEquals(4, ThrusterRatings.demandWatts(engine, ComponentGrade.LIGHT));
            assertEquals(8, ThrusterRatings.demandWatts(engine, ComponentGrade.STANDARD));
            assertEquals(64, ThrusterRatings.demandWatts(engine, ComponentGrade.CAPITAL));
        }
    }

    @Test
    @DisplayName("reactors declare watts by class and batteries store five seconds of the same class")
    void powerBlockClasses() {
        assertEquals(384, PowerBlockRatings.reactorCoreWatts(ComponentGrade.LIGHT));
        assertEquals(1024, PowerBlockRatings.reactorCoreWatts(ComponentGrade.STANDARD));
        assertEquals(4096, PowerBlockRatings.reactorCoreWatts(ComponentGrade.CAPITAL));
        assertEquals(38_400, PowerBlockRatings.storageWattTicks(ComponentGrade.LIGHT));
        assertEquals(102_400, PowerBlockRatings.storageWattTicks(ComponentGrade.STANDARD));
        assertEquals(409_600, PowerBlockRatings.storageWattTicks(ComponentGrade.CAPITAL));
        assertEquals(1_638_400, PowerBlockRatings.storageWattTicks(ComponentGrade.SUPERCAPITAL));
        assertEquals(6_553_600, PowerBlockRatings.storageWattTicks(ComponentGrade.STRATEGIC));
    }

    @Test
    @DisplayName("a standard array is the same object; light reaches 0.6x with half the targets a tier down")
    void sensorClasses() {
        SensorArrayTuning survey = new SensorArrayTuning(3200, 70, ScanTier.DEEP, 30, 2, 240, 60, 4, 360, 180, 300);
        SensorArrayTuning search = new SensorArrayTuning(1200, 240, ScanTier.BETTER, 10, 6, 400, 20, 5, 300, 60, 200);
        assertSame(survey, survey.inClass(ComponentGrade.STANDARD));

        SensorArrayTuning lightSurvey = survey.inClass(ComponentGrade.LIGHT);
        assertEquals(1920, lightSurvey.baseRangeMetres());
        assertEquals(1, lightSurvey.targetsPerArray());
        assertEquals(ScanTier.BETTER, lightSurvey.bestTier());
        SensorArrayTuning lightSearch = search.inClass(ComponentGrade.LIGHT);
        assertEquals(720, lightSearch.baseRangeMetres());
        assertEquals(3, lightSearch.targetsPerArray());
        assertEquals(ScanTier.BASIC, lightSearch.bestTier());
        SensorArrayTuning basic = new SensorArrayTuning(100, 90, ScanTier.BASIC, 10, 1, 10, 1, 1, 10, 0, 0);
        assertEquals(ScanTier.BASIC, basic.inClass(ComponentGrade.LIGHT).bestTier(),
                "an array that could earn nothing would not be a sensor");

        SensorArrayTuning capitalSurvey = survey.inClass(ComponentGrade.CAPITAL);
        assertEquals(4800, capitalSurvey.baseRangeMetres());
        assertEquals(4, capitalSurvey.targetsPerArray());
        assertEquals(ScanTier.DEEP, capitalSurvey.bestTier());
        for (ComponentGrade grade : ComponentGrade.throughCapital()) {
            SensorArrayTuning classed = survey.inClass(grade);
            assertEquals(survey.powerDrawWatts(), classed.powerDrawWatts(), grade.name());
            assertEquals(survey.heatPerSweep(), classed.heatPerSweep(), grade.name());
            assertEquals(survey.coolingPerTick(), classed.coolingPerTick(), grade.name());
            assertEquals(survey.baseArcDegrees(), classed.baseArcDegrees(), grade.name());
        }

        // ADR-0174, the owner's targets: search 3,600 / 7,200 m and survey 9,600 / 19,200 m, at three and six
        // times the standard reach, three and four times the targets, and the draw and heat that reach costs.
        assertEquals(3600, search.inClass(ComponentGrade.SUPERCAPITAL).baseRangeMetres());
        assertEquals(7200, search.inClass(ComponentGrade.STRATEGIC).baseRangeMetres());
        assertEquals(9600, survey.inClass(ComponentGrade.SUPERCAPITAL).baseRangeMetres());
        assertEquals(19200, survey.inClass(ComponentGrade.STRATEGIC).baseRangeMetres());
        assertEquals(6, survey.inClass(ComponentGrade.SUPERCAPITAL).targetsPerArray());
        assertEquals(8, survey.inClass(ComponentGrade.STRATEGIC).targetsPerArray());
        for (SensorArrayTuning hardware : java.util.List.of(search, survey)) {
            SensorArrayTuning superCap = hardware.inClass(ComponentGrade.SUPERCAPITAL);
            SensorArrayTuning strategic = hardware.inClass(ComponentGrade.STRATEGIC);
            assertEquals(hardware.powerDrawWatts() * 4, superCap.powerDrawWatts());
            assertEquals(hardware.powerDrawWatts() * 10, strategic.powerDrawWatts());
            assertEquals(hardware.heatPerSweep() * 2, superCap.heatPerSweep());
            assertEquals(hardware.coolingPerTick() * 3, strategic.coolingPerTick());
            assertEquals(hardware.baseArcDegrees(), strategic.baseArcDegrees(), "an array keeps its arc");
            assertEquals(hardware.bestTier(), strategic.bestTier());
        }
    }

    @Test
    @DisplayName("life support: half and four times a standard unit's gas and watts")
    void lifeSupportClasses() {
        AtmosphereTuning tuning = AtmosphereTuning.defaults();
        assertEquals(tuning.lifeSupportWatts(), LifeSupportMath.wattsFor(tuning, ComponentGrade.STANDARD));
        assertEquals(tuning.lifeSupportWatts() / 2, LifeSupportMath.wattsFor(tuning, ComponentGrade.LIGHT));
        assertEquals(tuning.lifeSupportWatts() * 4, LifeSupportMath.wattsFor(tuning, ComponentGrade.CAPITAL));
        assertEquals(500, LifeSupportMath.capacityPermille(ComponentGrade.LIGHT));
        assertEquals(1000, LifeSupportMath.capacityPermille(ComponentGrade.STANDARD));
        assertEquals(4000, LifeSupportMath.capacityPermille(ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("electronic warfare: half strength light; doubled, capped at 1000, three times the watts capital")
    void ewarClasses() {
        EwarEmitterTuning jammer = new EwarEmitterTuning(1500, 180, 800, 200, 5, 7, 400, 240, 300);
        EwarEmitterTuning decoy = new EwarEmitterTuning(900, 360, 500, 500, 3, 5, 240, 120, 400);
        assertSame(jammer, jammer.inClass(ComponentGrade.STANDARD));

        EwarEmitterTuning lightJammer = jammer.inClass(ComponentGrade.LIGHT);
        assertEquals(400, lightJammer.baseStrengthPermille());
        assertEquals(100, lightJammer.edgeStrengthPermille());
        assertEquals(240, lightJammer.powerDrawWatts());

        EwarEmitterTuning capitalJammer = jammer.inClass(ComponentGrade.CAPITAL);
        assertEquals(1000, capitalJammer.baseStrengthPermille(), "a strength is a fraction and caps at 1000");
        assertEquals(400, capitalJammer.edgeStrengthPermille());
        assertEquals(720, capitalJammer.powerDrawWatts());
        EwarEmitterTuning capitalDecoy = decoy.inClass(ComponentGrade.CAPITAL);
        assertEquals(1000, capitalDecoy.baseStrengthPermille());
        assertEquals(1000, capitalDecoy.edgeStrengthPermille());
        assertEquals(360, capitalDecoy.powerDrawWatts());
        for (ComponentGrade grade : ComponentGrade.values()) {
            EwarEmitterTuning classed = jammer.inClass(grade);
            assertEquals(jammer.heatPerTick(), classed.heatPerTick());
            assertEquals(jammer.coolingPerTick(), classed.coolingPerTick());
        }
        for (ComponentGrade grade : ComponentGrade.throughCapital()) {
            assertEquals(jammer.baseRangeMetres(), jammer.inClass(grade).baseRangeMetres());
        }
        // ADR-0174: above capital a strength is already capped, so the class buys reach, at six and twelve
        // times the standard draw.
        EwarEmitterTuning superJammer = jammer.inClass(ComponentGrade.SUPERCAPITAL);
        EwarEmitterTuning strategicJammer = jammer.inClass(ComponentGrade.STRATEGIC);
        assertEquals(3000, superJammer.baseRangeMetres());
        assertEquals(4500, strategicJammer.baseRangeMetres());
        assertEquals(1000, strategicJammer.baseStrengthPermille());
        assertEquals(1440, superJammer.powerDrawWatts());
        assertEquals(2880, strategicJammer.powerDrawWatts());

        SpoofTuning spoof = SpoofTuning.DEFAULT;
        assertEquals(spoof.launchIntervalTicks(), spoof.launchIntervalTicksFor(ComponentGrade.STANDARD));
        assertEquals(spoof.launchIntervalTicks(), spoof.launchIntervalTicksFor(ComponentGrade.LIGHT));
        assertEquals(spoof.launchIntervalTicks() / 2, spoof.launchIntervalTicksFor(ComponentGrade.CAPITAL),
                "twice the decoys over an engagement");
    }
}
