package dev.voidcraft.domain.lifesupport;

/**
 * Whether a gas mix keeps an unsuited person alive (ADR-0107 D2).
 *
 * <p>The line is oxygen partial pressure — total pressure times the oxygen share — at 16 kPa, the
 * usual onset of hypoxia; sea-level air is 21.2 kPa. It is partial pressure rather than total
 * pressure because ADR-0034 kept two species precisely so that a room full of inert gas at a
 * comfortable pressure could be the room that kills, and so that a room venting through a breach
 * stops being breathable before it reaches vacuum (at Earth's mix, below about 76% of sea level).
 */
public final class Breathability {

    /** The least oxygen partial pressure a person can breathe, in pascals. */
    public static final double MIN_OXYGEN_PARTIAL_PRESSURE_PASCALS = 16_000.0;

    private Breathability() {
    }

    /**
     * @param pressurePascals total pressure
     * @param oxygenFraction the oxygen share of the mix, in {@code [0, 1]}
     * @return whether an unsuited person can breathe it; false for any value that is not a number
     */
    public static boolean isBreathable(double pressurePascals, double oxygenFraction) {
        double partial = pressurePascals * oxygenFraction;
        // Written as a negated comparison so a NaN falls through to "not breathable", the safe side.
        return !(partial < MIN_OXYGEN_PARTIAL_PRESSURE_PASCALS) && !Double.isNaN(partial);
    }
}
