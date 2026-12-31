package dev.voidcraft.adapter.fabric.content;

import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.gravity.GravityFieldRatings;
import dev.voidcraft.model.hullfield.CloakTuning;
import dev.voidcraft.model.hullfield.HullFieldTuning;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.presentation.EnergyFormat;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.shield.ShieldEmitterSupport;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorPowerHeatMath;
import dev.voidcraft.model.tractor.TractorTuning;
import dev.voidcraft.model.transporter.PatternBufferRatings;
import dev.voidcraft.model.transporter.TransporterTuning;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/**
 * The tooltip every graded family's block shows, built from the model tuning the server runs
 * (Issue #271).
 *
 * <p>Families whose ratings live in the model — weapons, launchers, magazines, point defense,
 * actuators, reactor cores and storage — quote absolute numbers. Families whose standard hardware
 * is configured in the domain, which this module may not name (ADR-0002) — sensor arrays,
 * electronic warfare, life support and shield emitters — quote their class as a factor of the
 * standard hardware, using the same factor the simulation applies. Every tooltip ends with the
 * class's hit points.
 */
public final class ComponentClassStats {

    private ComponentClassStats() {
    }

    /** A beam mount: shot energy, reach, and charge draw. */
    public static ComponentClassTooltip beamMount(ComponentGrade grade) {
        return weapon(WeaponKind.BEAM, grade);
    }

    /** A spinal mount: shot energy, reach, and charge draw. */
    public static ComponentClassTooltip spinalMount(ComponentGrade grade) {
        return weapon(WeaponKind.SPINAL, grade);
    }

    /**
     * A phaser array (Issue #272): its half-arc, then shot energy, reach and charge draw. The arc
     * leads, because it is what a phaser array is chosen for.
     */
    public static ComponentClassTooltip phaserArray(ComponentGrade grade) {
        WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.half_arc", tuning.arcToleranceMilliDegrees() / 1000),
                stat("tooltip.voidcraft.stat.shot", tuning.shotEnergyCost()),
                stat("tooltip.voidcraft.stat.range_blocks", tuning.maxRangeCells()),
                stat("tooltip.voidcraft.stat.charge_watts", tuning.chargeRateWattsPerTick()));
    }

    /** A Nullstar launcher (ADR-0151): shot energy, reach, and charge draw. */
    public static ComponentClassTooltip nullstarLauncher(ComponentGrade grade) {
        return weapon(WeaponKind.NULLSTAR, grade);
    }

    /**
     * A flak cannon (Issue #716): its half-arc, shell energy and burst radius, reach, and charge
     * draw, from the same tunings the server fires it with.
     */
    public static ComponentClassTooltip flakCannon(ComponentGrade grade) {
        WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.FLAK, grade);
        dev.voidcraft.model.weapon.FlakTuning flak = dev.voidcraft.model.weapon.FlakTuning.of(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.half_arc", tuning.arcToleranceMilliDegrees() / 1000),
                stat("tooltip.voidcraft.stat.flak_shell", flak.shellEnergy(), flak.burstRadiusCells()),
                stat("tooltip.voidcraft.stat.range_blocks", flak.maxRangeMetres()),
                stat("tooltip.voidcraft.stat.charge_watts", tuning.chargeRateWattsPerTick()));
    }

    private static ComponentClassTooltip weapon(WeaponKind kind, ComponentGrade grade) {
        WeaponTuning tuning = WeaponTuning.forKind(kind, grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.shot", tuning.shotEnergyCost()),
                stat("tooltip.voidcraft.stat.range_blocks", tuning.maxRangeCells()),
                stat("tooltip.voidcraft.stat.charge_watts", tuning.chargeRateWattsPerTick()));
    }

    /**
     * A tractor emitter (ADR-0081 D1): the most force it pulls with, its reach, and its draw at full
     * strength across its range, from the same {@link TractorTuning} the server runs it at.
     */
    public static ComponentClassTooltip tractorEmitter(ComponentGrade grade) {
        TractorTuning tuning = TractorTuning.forGrade(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.tractor_force", thrust(tuning.maxForceNewtons())),
                stat("tooltip.voidcraft.stat.range_metres", trim(tuning.rangeMetres())),
                stat("tooltip.voidcraft.stat.watts_span",
                        TractorPowerHeatMath.demandWatts(tuning, TractorEmitterExtension.MIN_STRENGTH_PERMILLE, 0.0),
                        TractorPowerHeatMath.demandWatts(tuning, TractorEmitterExtension.MAX_STRENGTH_PERMILLE,
                                tuning.rangeMetres())));
    }

    /** A launcher mount: what it chambers and what it draws. */
    public static ComponentClassTooltip launcherMount(ComponentGrade grade) {
        boolean torpedo = LauncherTuning.chambers(MunitionKind.TORPEDO, grade);
        boolean missile = LauncherTuning.chambers(MunitionKind.MISSILE, grade);
        List<Component> stats = new ArrayList<>();
        if (torpedo && missile) {
            stats.add(stat("tooltip.voidcraft.stat.chambers_either"));
            stats.add(stat("tooltip.voidcraft.stat.watts_pair",
                    LauncherTuning.forKind(MunitionKind.TORPEDO, grade).launchPowerWatts(),
                    LauncherTuning.forKind(MunitionKind.MISSILE, grade).launchPowerWatts()));
        } else {
            MunitionKind only = torpedo ? MunitionKind.TORPEDO : MunitionKind.MISSILE;
            stats.add(stat(switch (grade) {
                case CAPITAL -> "tooltip.voidcraft.stat.chambers_heavy_torpedo";
                case SUPERCAPITAL -> "tooltip.voidcraft.stat.chambers_siege_torpedo";
                case STRATEGIC -> "tooltip.voidcraft.stat.chambers_strategic_torpedo";
                case LIGHT, STANDARD -> "tooltip.voidcraft.stat.chambers_missile";
            }));
            stats.add(stat("tooltip.voidcraft.stat.watts", LauncherTuning.forKind(only, grade).launchPowerWatts()));
        }
        return tooltip(grade, stats);
    }

    /** A magazine: rounds of each munition, and that it feeds only its own class. */
    public static ComponentClassTooltip magazine(ComponentGrade grade) {
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.magazine",
                        MagazineTuning.forKind(MunitionKind.TORPEDO, grade).capacity(),
                        MagazineTuning.forKind(MunitionKind.MISSILE, grade).capacity()),
                stat("tooltip.voidcraft.stat.same_class_launcher"));
    }

    /** A point-defense mount: field of fire, cycle, and whether it has manual control. */
    public static ComponentClassTooltip pointDefense(ComponentGrade grade) {
        PointDefenseTuning tuning = PointDefenseTuning.forGrade(grade);
        List<Component> stats = new ArrayList<>();
        stats.add(stat("tooltip.voidcraft.stat.field_of_fire", tuning.fieldOfFireMilliDegrees() / 1000));
        stats.add(stat("tooltip.voidcraft.stat.cycle_ticks", tuning.cooldownTicks()));
        if (!PointDefenseTuning.modeSupported(PointDefenseMode.MANUAL, grade)) {
            stats.add(stat("tooltip.voidcraft.stat.automatic_only"));
        }
        return tooltip(grade, stats);
    }

    /** An actuator of one family: thrust and draw. */
    public static ComponentClassTooltip actuator(ThrusterRatings.Family family, ComponentGrade grade) {
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.thrust", thrust(ThrusterRatings.maxThrustNewtons(family, grade))),
                stat("tooltip.voidcraft.stat.watts", ThrusterRatings.demandWatts(family, grade)));
    }

    /** A reactor core: declared output, and for a light or capital core, that it is coolable. */
    public static ComponentClassTooltip reactorCore(ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        stats.add(stat("tooltip.voidcraft.stat.output_watts", PowerBlockRatings.reactorCoreWatts(grade)));
        switch (grade) {
            case LIGHT, CAPITAL -> stats.add(stat("tooltip.voidcraft.stat.coolable"));
            // ADR-0174: the two larger cores are coolable only up to a continuous line below full output.
            case SUPERCAPITAL, STRATEGIC -> stats.add(stat("tooltip.voidcraft.stat.coolable_line",
                    coolableLinePercent(grade)));
            case STANDARD -> {
                // ADR-0017's warp-core profile, unchanged (#241)
            }
        }
        return tooltip(grade, stats);
    }

    /** A storage block: declared capacity. */
    public static ComponentClassTooltip powerStorage(ComponentGrade grade) {
        return tooltip(grade, stat("tooltip.voidcraft.stat.storage", PowerBlockRatings.storageWattTicks(grade)));
    }

    /** A shield emitter: its weight against a standard emitter, and whether it can overcharge. */
    public static ComponentClassTooltip shieldEmitter(ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        if (grade != ComponentGrade.STANDARD) {
            stats.add(stat("tooltip.voidcraft.stat.emitter_weight",
                    factor(ShieldEmitterSupport.weightPermille(grade))));
        }
        if (!ShieldEmitterSupport.canOvercharge(grade)) {
            stats.add(stat("tooltip.voidcraft.stat.no_overcharge"));
        }
        if (grade.aboveCapital()) {
            dev.voidcraft.model.shield.ShieldTuning shields = dev.voidcraft.model.shield.ShieldTuning.defaults();
            long nominal = (long) shields.perEmitterCapacityWattTicks()
                    * ShieldEmitterSupport.weightPermille(grade) / 1000L;
            long overcharged = nominal * shields.maxOverchargePermille() / 1000L;
            stats.add(stat("tooltip.voidcraft.stat.shield_capacity", EnergyFormat.grouped(nominal),
                    EnergyFormat.grouped(overcharged)));
        }
        return tooltip(grade, stats);
    }

    /** A sensor array: reach and targets against the standard array, and its tier. */
    public static ComponentClassTooltip sensorArray(ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        if (grade != ComponentGrade.STANDARD) {
            stats.add(stat("tooltip.voidcraft.stat.sensor",
                    factor(SensorArrayTuning.rangePermille(grade)),
                    factor(SensorArrayTuning.targetsPermille(grade))));
        }
        if (grade == ComponentGrade.LIGHT) {
            stats.add(stat("tooltip.voidcraft.stat.shallower_tier"));
        }
        return tooltip(grade, stats);
    }

    /**
     * The long-range array (plan 8.10): how far it hears a ship, in its class.
     *
     * @param grade its class
     * @return its tooltip
     */
    public static ComponentClassTooltip longRangeArray(ComponentGrade grade) {
        return tooltip(grade, stat("tooltip.voidcraft.stat.long_range_array",
                reach(dev.voidcraft.model.survey.SurveyInstrumentClasses.longRangeReachMetres(grade))));
    }

    /**
     * A survey instrument (plan 8.4): its reach (or flare warning) and its draw, in its class.
     *
     * @param kind the instrument
     * @param grade its class
     * @return its tooltip
     */
    public static ComponentClassTooltip surveyInstrument(dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind kind,
            ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        if (kind == dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind.STELLAR_SCANNER) {
            stats.add(stat("tooltip.voidcraft.stat.flare_warning", kind.flareWarningTicks(grade) / 1200));
        } else {
            stats.add(stat("tooltip.voidcraft.stat.survey_reach", reach(kind.tuning(grade).rangeMetres())));
        }
        stats.add(stat("tooltip.voidcraft.stat.draws", kind.tuning(grade).powerDrawWatts()));
        return tooltip(grade, stats);
    }

    /** {@code 500 m}, {@code 20 km}, {@code 1,600 km}. */
    static String reach(long metres) {
        return metres < 1_000 ? metres + " m" : String.format(java.util.Locale.ROOT, "%,d km", metres / 1_000);
    }

    /** A life-support unit: gas moved and watts drawn, against the standard unit. */
    public static ComponentClassTooltip lifeSupport(ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        if (grade != ComponentGrade.STANDARD) {
            stats.add(stat("tooltip.voidcraft.stat.life_support", factor(LifeSupportMath.capacityPermille(grade))));
        }
        return tooltip(grade, stats);
    }

    /** A warp coil (ADR-0171): its charging and sustaining draw and its speed against the standard coil. */
    public static ComponentClassTooltip warpCoil(ComponentGrade grade) {
        var tuning = dev.voidcraft.model.warp.WarpCoilRatings.tuningFor(grade);
        return tooltip(grade, stat("tooltip.voidcraft.stat.warp_coil", tuning.chargeWatts(), tuning.sustainWatts(),
                factor((int) Math.round(tuning.speedFactor() * 1000))));
    }

    /** A Transwarp or Riptide core: what it draws while its drive is in hand, and the top factor it allows. */
    public static ComponentClassTooltip driveCore(ComponentGrade grade) {
        return tooltip(grade, stat("tooltip.voidcraft.stat.drive_core",
                dev.voidcraft.model.warp.WarpDriveRatings.coreWatts(grade),
                dev.voidcraft.model.warp.WarpFactors.top(grade)));
    }

    /** A warp scanner (ADR-0186): how far it reads a forming warp field, and its draw. */
    public static ComponentClassTooltip warpScanner(ComponentGrade grade) {
        return tooltip(grade, stat("tooltip.voidcraft.stat.warp_scanner",
                dev.voidcraft.model.warp.WarpScannerClasses.rangeMetres(grade) / 1000,
                dev.voidcraft.model.warp.WarpScannerClasses.drawWatts(grade)));
    }

    /** An artificial-gravity generator: its field's reach and its draw (ADR-0079). */
    public static ComponentClassTooltip gravityGenerator(ComponentGrade grade) {
        return tooltip(grade, stat("tooltip.voidcraft.stat.gravity_field", GravityFieldRatings.radiusBlocks(grade),
                GravityFieldRatings.powerDrawWatts(grade)));
    }

    /**
     * A hull field emitter (ADR-0148): its reach over the hull, the energy it holds, the largest hole it seals, and
     * its draw from holding to restoring, from the same {@link HullFieldTuning} the server runs it at.
     */
    public static ComponentClassTooltip hullFieldEmitter(ComponentGrade grade) {
        HullFieldTuning tuning = HullFieldTuning.forGrade(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.hull_field_reach", tuning.coverageRadiusBlocks()),
                stat("tooltip.voidcraft.stat.hull_field_energy", tuning.capacityEnergy()),
                stat("tooltip.voidcraft.stat.breach_cells", tuning.breachCellsPerCluster()),
                stat("tooltip.voidcraft.stat.watts_span", tuning.holdWatts(),
                        tuning.holdWatts() + tuning.regenWatts()));
    }

    /**
     * A transporter core (ADR-0152): how many pads it runs at once and how far, its binding reach, and its draw from
     * idle to charging, from the same {@link TransporterTuning} the server runs it at.
     */
    public static ComponentClassTooltip transporterCore(ComponentGrade grade) {
        TransporterTuning tuning = TransporterTuning.of(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.transporter_pads", tuning.pads(), trim(tuning.rangeMetres())),
                stat("tooltip.voidcraft.stat.transporter_binding", tuning.bindingRadius()),
                stat("tooltip.voidcraft.stat.watts_span", tuning.idleWatts(), tuning.chargingWatts()));
    }

    /** A pattern buffer (ADR-0152): its draw from idle to an operation in progress. */
    public static ComponentClassTooltip patternBuffer(ComponentGrade grade) {
        PatternBufferRatings ratings = PatternBufferRatings.of(grade);
        return tooltip(grade, stat("tooltip.voidcraft.stat.watts_span", ratings.idleWatts(), ratings.activeWatts()));
    }

    /** A transport inhibitor (plan section 5.8): the rooms it protects and its draw while on. */
    public static ComponentClassTooltip transportInhibitor(ComponentGrade grade) {
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.inhibitor_reach",
                        dev.voidcraft.model.transporter.InhibitorRatings.reach(grade)),
                stat("tooltip.voidcraft.stat.watts", dev.voidcraft.model.transporter.InhibitorRatings.watts(grade)));
    }

    /** A holographic projector table (plan section 5.7): its hologram volume and its draw. */
    public static ComponentClassTooltip holoProjector(ComponentGrade grade) {
        dev.voidcraft.model.transporter.ProjectorRatings ratings =
                dev.voidcraft.model.transporter.ProjectorRatings.of(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.projector_volume", ratings.width(), ratings.width(), ratings.height()),
                stat("tooltip.voidcraft.stat.watts", ratings.watts()));
    }

    /** A cloaking device (ADR-0148): the engine thrust it stays stable under, and its draw in each mode. */
    public static ComponentClassTooltip cloakingDevice(ComponentGrade grade) {
        CloakTuning tuning = CloakTuning.forGrade(grade);
        return tooltip(grade,
                stat("tooltip.voidcraft.stat.cloak_rating", thrust(tuning.stableThrustNewtons())),
                stat("tooltip.voidcraft.stat.cloak_watts", tuning.camouflageWatts(), tuning.cloakWatts()));
    }

    /** A jammer: strength and draw against the standard jammer, and whether it is noise-only. */
    public static ComponentClassTooltip jammer(ComponentGrade grade) {
        List<Component> stats = ewar(grade);
        if (grade == ComponentGrade.LIGHT) {
            stats.add(stat("tooltip.voidcraft.stat.noise_only"));
        }
        return tooltip(grade, stats);
    }

    /** A decoy launcher: strength and draw against the standard launcher, and its decoy rate. */
    public static ComponentClassTooltip decoyLauncher(ComponentGrade grade) {
        List<Component> stats = ewar(grade);
        if (grade == ComponentGrade.CAPITAL) {
            stats.add(stat("tooltip.voidcraft.stat.decoy_rate"));
        } else if (grade.aboveCapital()) {
            stats.add(stat("tooltip.voidcraft.stat.decoy_rate_times", grade == ComponentGrade.SUPERCAPITAL ? 3 : 4));
        }
        return tooltip(grade, stats);
    }

    /**
     * The share of a supercapital or strategic core's declared output its cooling sheds continuously, from the
     * same profile the reactor runs (ADR-0174).
     */
    static int coolableLinePercent(ComponentGrade grade) {
        dev.voidcraft.model.power.ReactorProfile profile =
                dev.voidcraft.model.power.ReactorTuning.defaults().profileFor(PowerBlockRatings.reactorCoreWatts(grade),
                        grade);
        long sheddable = (long) profile.coolingRemovalPerTick() - profile.idleHeatPerTick();
        long atFull = (long) PowerBlockRatings.reactorCoreWatts(grade) * profile.heatPerHundredWatts() / 100L;
        return (int) Math.min(100L, sheddable * 100L / atFull);
    }

    private static List<Component> ewar(ComponentGrade grade) {
        List<Component> stats = new ArrayList<>();
        if (grade != ComponentGrade.STANDARD) {
            stats.add(stat("tooltip.voidcraft.stat.ewar",
                    factor(EwarEmitterTuning.strengthPermille(grade)),
                    factor(EwarEmitterTuning.powerPermille(grade))));
        }
        return stats;
    }

    private static ComponentClassTooltip tooltip(ComponentGrade grade, Component... stats) {
        return tooltip(grade, new ArrayList<>(List.of(stats)));
    }

    private static ComponentClassTooltip tooltip(ComponentGrade grade, List<Component> stats) {
        List<Component> all = new ArrayList<>(stats);
        all.add(stat("tooltip.voidcraft.stat.hit_points", grade.maxHealth()));
        return new ComponentClassTooltip(grade, all);
    }

    private static Component stat(String key, Object... args) {
        return Component.translatable(key, args);
    }

    /** {@code 250 kN}, {@code 2.5 MN}, {@code 40 MN}. */
    static String thrust(double newtons) {
        if (newtons >= 1_000_000.0) {
            return trim(newtons / 1_000_000.0) + " MN";
        }
        return trim(newtons / 1_000.0) + " kN";
    }

    /** {@code ×0.6}, {@code ×2}, {@code ×1.5}: a class factor as a player reads it. */
    static String factor(int permille) {
        return "×" + trim(permille / 1000.0);
    }

    private static String trim(double value) {
        String text = String.format(Locale.ROOT, "%.2f", value);
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }
}
