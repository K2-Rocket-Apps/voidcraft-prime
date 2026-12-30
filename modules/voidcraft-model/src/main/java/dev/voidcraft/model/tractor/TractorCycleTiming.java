package dev.voidcraft.model.tractor;

/**
 * How long one emitter class takes over each timed phase of its cycle (tractor v2), in Voidcraft ticks.
 *
 * <p>Standard: boot 36 (1.8 s) and charge 24 (1.2 s), so a cold engage fires 3.0 s after the press; a quick start
 * (the ship already holds the hull, or lost it in the last five seconds) charges in 20 (1.0 s) with no boot.
 * Heavier classes take longer. {@code reachTicks} is how long a fired beam takes to reach its hull before the
 * force ramps in, the films' 0.42 s.
 *
 * @param bootTicks cold to open
 * @param chargeTicks open to fire
 * @param quickTicks a quick start, cold or open, to fire
 * @param closingTicks open to cold
 * @param reachTicks fire to the force starting
 */
public record TractorCycleTiming(int bootTicks, int chargeTicks, int quickTicks, int closingTicks, int reachTicks) {

    /** Light: 1.2 s boot, 0.8 s charge, 0.7 s quick. */
    public static final TractorCycleTiming LIGHT = new TractorCycleTiming(24, 16, 14, 24, 8);
    /** Standard: 1.8 s boot, 1.2 s charge, 1.0 s quick (the owner's default). */
    public static final TractorCycleTiming STANDARD = new TractorCycleTiming(36, 24, 20, 24, 8);
    /** Capital: 2.4 s boot, 1.6 s charge, 1.3 s quick. */
    public static final TractorCycleTiming CAPITAL = new TractorCycleTiming(48, 32, 26, 24, 8);
    /** Supercapital: 3.0 s boot, 2.0 s charge, 1.6 s quick. */
    public static final TractorCycleTiming SUPERCAPITAL = new TractorCycleTiming(60, 40, 32, 24, 8);
    /** Strategic: 3.6 s boot, 2.4 s charge, 2.0 s quick. */
    public static final TractorCycleTiming STRATEGIC = new TractorCycleTiming(72, 48, 40, 24, 8);

    public TractorCycleTiming {
        if (bootTicks < 1 || chargeTicks < 1 || quickTicks < 1 || closingTicks < 1 || reachTicks < 0) {
            throw new IllegalArgumentException("every timed phase takes at least a tick");
        }
    }

    /** @return ticks from a cold press to the beam firing */
    public int coldStartTicks() {
        return bootTicks + chargeTicks;
    }
}
