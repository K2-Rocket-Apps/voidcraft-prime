package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * One transporter core class's numbers (plan sections 5.2 and 13). Every value is PROPOSED until T14 measures it.
 *
 * <p>Energies are in watt-ticks, the unit shield charge uses (watts held for one tick).
 *
 * @param grade the core class
 * @param pads how many pads one operation may use
 * @param rangeMetres the nominal range; a stable lock is reachable only within about 0.71 of it ({@link
 *     LockQualityMath})
 * @param bindingRadius how far, in blocks, pads, emitters, buffers and consoles bind to the core
 * @param idleWatts the core's demand while idle
 * @param targetingWatts the core's demand while targeting or locking
 * @param chargingWatts the core's highest demand while pre-charging
 * @param baseEnergy energy every operation needs
 * @param passengerEnergy energy each passenger adds
 * @param rangeEnergy energy a transport at the full nominal range adds, pro rata below it
 * @param heatPerKiloWattTick heat units per 1,000 W·t consumed
 * @param coolingPerTick heat units shed each tick
 * @param heatCapacity heat units at 100%; the warning is at 60%, the trip at 85%, damage beyond 100%
 * @param cooldownTicks ticks after an operation before the next may energize
 */
public record TransporterTuning(ComponentGrade grade, int pads, double rangeMetres, int bindingRadius,
        int idleWatts, int targetingWatts, int chargingWatts, int baseEnergy, int passengerEnergy, int rangeEnergy,
        int heatPerKiloWattTick, int coolingPerTick, int heatCapacity, int cooldownTicks) {

    /** The LIGHT core: one pad, 256 m. */
    public static final TransporterTuning LIGHT =
            new TransporterTuning(ComponentGrade.LIGHT, 1, 256, 8, 20, 60, 300, 3_000, 2_000, 2_000, 10, 2, 1_000, 240);
    /** The STANDARD core: two pads, 1,024 m. */
    public static final TransporterTuning STANDARD = new TransporterTuning(
            ComponentGrade.STANDARD, 2, 1_024, 12, 40, 120, 600, 6_000, 3_000, 4_000, 8, 3, 1_600, 200);
    /** The CAPITAL core: four pads, 4,096 m. */
    public static final TransporterTuning CAPITAL = new TransporterTuning(
            ComponentGrade.CAPITAL, 4, 4_096, 16, 80, 250, 1_500, 12_000, 4_000, 8_000, 6, 6, 3_000, 160);

    /** The SUPERCAPITAL core (ADR-0174): six pads, 8,192 m. */
    public static final TransporterTuning SUPERCAPITAL = new TransporterTuning(
            ComponentGrade.SUPERCAPITAL, 6, 8_192, 20, 160, 500, 3_000, 24_000, 5_000, 16_000, 5, 12, 6_000, 140);
    /** The STRATEGIC core (ADR-0174): eight pads, 16,384 m. */
    public static final TransporterTuning STRATEGIC = new TransporterTuning(
            ComponentGrade.STRATEGIC, 8, 16_384, 24, 320, 1_000, 6_000, 48_000, 6_000, 32_000, 4, 24, 12_000, 120);

    public TransporterTuning {
        Objects.requireNonNull(grade, "grade");
        if (pads < 1 || !(rangeMetres > 0) || !Double.isFinite(rangeMetres) || bindingRadius < 1 || idleWatts < 0
                || targetingWatts < idleWatts || chargingWatts < targetingWatts || baseEnergy < 0
                || passengerEnergy < 0 || rangeEnergy < 0 || heatPerKiloWattTick < 0 || coolingPerTick < 0
                || heatCapacity < 1 || cooldownTicks < 0) {
            throw new IllegalArgumentException("invalid transporter tuning for " + grade);
        }
    }

    /**
     * @param grade a core class
     * @return its tuning
     */
    public static TransporterTuning of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }
}
