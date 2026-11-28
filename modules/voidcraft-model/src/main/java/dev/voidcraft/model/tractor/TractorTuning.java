package dev.voidcraft.model.tractor;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * One tractor emitter class: its force, its reach, and its power scale, over the shared
 * {@link TractorBehaviour} (ADR-0072 D4, ADR-0081 D1).
 *
 * <p>Three classes ship, one per component grade (ADR-0070): {@link #LIGHT} for shuttles and small
 * hulls, {@link #STANDARD} for ordinary towing, {@link #CAPITAL} for a flagship's beam that grabs and
 * moves whole ships. {@code TractorTypes.tuningOf} picks one from the emitter's grade. Nothing else in
 * the simulation reads a grade: every force, range, cone and wattage is taken from the emitter's own
 * tuning, so several emitters of different classes on one target simply add.
 *
 * <p>1.5 MN out-pulls a maneuvering thruster (250 kN) and loses to a main engine's full burn
 * (2.5 MN): a disabled hull can be towed, and a hull under power can fight its way out
 * ({@code OVERSTRAINED}). A light beam's 0.5 MN loses to that engine at once; a capital beam's 12 MN out-pulls
 * it several times over. Whatever the class, the shared acceleration limit ({@link TractorBehaviour}) still
 * caps a beam at the lighter hull's mass times the Helm stick's 20 m/s².
 *
 * @param grade the class name, lower-case, for diagnostics
 * @param maxForceNewtons the emitter's force cap at full strength, power, health and range
 * @param rangeMetres the reach an engage may latch within
 * @param powerMultiplierPermille how this class's draw scales the shared wattage, 1000 = ×1
 * @param behaviour everything the classes share
 */
public record TractorTuning(
        String grade, double maxForceNewtons, double rangeMetres, int powerMultiplierPermille,
        TractorBehaviour behaviour) {

    /** The light emitter, for shuttles and small hulls: 0.5 MN, 64 m, half the standard draw (20–120 W). */
    public static final TractorTuning LIGHT =
            new TractorTuning("light", 500_000.0, 64.0, 500, TractorBehaviour.DEFAULT);

    /** The standard emitter: 1.5 MN, 96 m, 40–240 W. */
    public static final TractorTuning STANDARD =
            new TractorTuning("standard", 1_500_000.0, 96.0, 1000, TractorBehaviour.DEFAULT);

    /** The capital emitter, a flagship's: 12 MN, 160 m, six times the standard draw (240–1,440 W). */
    public static final TractorTuning CAPITAL =
            new TractorTuning("capital", 12_000_000.0, 160.0, 6_000, TractorBehaviour.DEFAULT);

    /** The supercapital emitter (ADR-0174): 60 MN, 224 m, twenty times the standard draw. */
    public static final TractorTuning SUPERCAPITAL =
            new TractorTuning("supercapital", 60_000_000.0, 224.0, 20_000, TractorBehaviour.DEFAULT);

    /** The strategic emitter (ADR-0174): 240 MN, 288 m, sixty times the standard draw. */
    public static final TractorTuning STRATEGIC =
            new TractorTuning("strategic", 240_000_000.0, 288.0, 60_000, TractorBehaviour.DEFAULT);

    public TractorTuning {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(behaviour, "behaviour");
        if (grade.isBlank()) {
            throw new IllegalArgumentException("grade must be named");
        }
        if (!(maxForceNewtons > 0.0) || !Double.isFinite(maxForceNewtons)) {
            throw new IllegalArgumentException("maxForceNewtons must be finite and positive");
        }
        if (!(rangeMetres > behaviour.minStandoffMetres()) || !Double.isFinite(rangeMetres)) {
            throw new IllegalArgumentException("range must be finite and longer than the minimum standoff");
        }
        if (powerMultiplierPermille <= 0) {
            throw new IllegalArgumentException("powerMultiplierPermille must be positive");
        }
    }

    /**
     * The tuning of one class: the one place a grade becomes a tractor's force, range and draw.
     *
     * @param grade the emitter's class
     * @return {@link #LIGHT}, {@link #STANDARD} or {@link #CAPITAL}
     */
    public static TractorTuning forGrade(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }

    /** @return the length past which a latched link breaks as {@code OUT_OF_RANGE} */
    public double breakRangeMetres() {
        return rangeMetres * behaviour.breakRangeFactor();
    }

    /** @return the length a push reels out to before it lets go */
    public double pushReleaseMetres() {
        return rangeMetres * behaviour.pushReleaseRangeFraction();
    }
}
