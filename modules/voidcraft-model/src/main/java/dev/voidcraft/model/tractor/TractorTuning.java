package dev.voidcraft.model.tractor;

import java.util.Objects;

/**
 * One tractor emitter class: its force, its reach, and its power scale, over the shared
 * {@link TractorBehaviour} (ADR-0072 D4).
 *
 * <p><b>Only {@link #STANDARD} ships.</b> The owner's LIGHT (0.5 MN, 64 m) and CAPITAL (12 MN, 160 m,
 * power ×6) classes arrive with the component-class work that gives a placed block a grade; each is
 * one more constant here, for example
 * {@code new TractorTuning("capital", 12_000_000.0, 160.0, 6_000, TractorBehaviour.DEFAULT)}, and a
 * matching entry in {@code TractorTypes.tuningOf}. Nothing else in the simulation reads a grade: every
 * force, range, cone and wattage is taken from the emitter's own tuning, so several emitters of
 * different classes on one target simply add.
 *
 * <p>1.5 MN out-pulls a maneuvering thruster (250 kN) and loses to a main engine's full burn
 * (2.5 MN): a disabled hull can be towed, and a hull under power can fight its way out
 * ({@code OVERSTRAINED}).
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

    /** The standard emitter: 1.5 MN, 96 m, 40–240 W. */
    public static final TractorTuning STANDARD =
            new TractorTuning("standard", 1_500_000.0, 96.0, 1000, TractorBehaviour.DEFAULT);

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

    /** @return the length past which a latched link breaks as {@code OUT_OF_RANGE} */
    public double breakRangeMetres() {
        return rangeMetres * behaviour.breakRangeFactor();
    }

    /** @return the length a push reels out to before it lets go */
    public double pushReleaseMetres() {
        return rangeMetres * behaviour.pushReleaseRangeFraction();
    }
}
