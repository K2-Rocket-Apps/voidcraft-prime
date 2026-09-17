package dev.voidcraft.model.ewar;

import java.util.Objects;

/**
 * The arithmetic of one electronic-warfare emitter: how hardware, power, heat, damage, range and
 * aspect become a single interference strength.
 *
 * <p>Pure and deterministic, on the pattern of {@code SensorSuiteMath} and {@code ScanProgression}.
 * It holds no constant an operator cannot retune, and it cannot see anything belonging to the
 * ship being interfered with — the only inputs are the emitter's own hardware and the geometry
 * between the two hulls. An implementation that could reach the target's state is an
 * implementation that could accidentally change it, and this one has nothing to reach with.
 *
 * <p>An emitter is silent for four independent physical reasons, each a state the rest of the
 * simulation can already put it in: it is in standby, it is unpowered, it is damaged past its tuned
 * floor, or it is saturated with heat. Every one of them returns zero rather than a small number,
 * because "barely jamming" and "not jamming" should not be the same observable.
 */
public final class EwarMath {

    private EwarMath() {
    }

    /**
     * The strength an emitter is radiating at its source, before any geometry.
     *
     * @param tuning the emitter's tuning
     * @param mode the commanded mode
     * @param healthPermille the component's health, 0 to 1000
     * @param servedWatts the power actually delivered to it this tick, non-negative
     * @param heat the emitter's current heat, non-negative
     * @param operable whether the component's operating state allows it to run
     * @return the radiated strength in permille, 0 to 1000
     */
    public static int radiatedStrengthPermille(
            EwarEmitterTuning tuning,
            EwarMode mode,
            int healthPermille,
            int servedWatts,
            int heat,
            boolean operable) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(mode, "mode");
        requirePermille(healthPermille, "healthPermille");
        if (servedWatts < 0) {
            throw new IllegalArgumentException("servedWatts must not be negative, got " + servedWatts);
        }
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (!operable
                || !mode.emitting()
                || healthPermille < tuning.minimumHealthPermille()
                || servedWatts < tuning.powerDrawWatts()
                || heat >= tuning.heatLimit()) {
            return 0;
        }
        long strength = (long) tuning.baseStrengthPermille() * mode.strengthPermille() / 1000L;
        return (int) Math.max(0L, Math.min(1000L, strength * healthPermille / 1000L));
    }

    /**
     * How much of a radiated strength survives the distance to the ship being interfered with.
     *
     * <p>Linear to nothing at the emitter's reach, which is the same falloff shape
     * {@code ScanProgression} uses for a sensor return. At or beyond the reach the answer is zero
     * rather than a floor: an emitter out of range is not a weak emitter.
     *
     * @param distanceMetres how far away the affected hull is, non-negative
     * @param rangeMetres the emitter's effective reach in its current mode
     * @return the surviving fraction in permille, 0 to 1000
     */
    public static int rangeFalloffPermille(double distanceMetres, int rangeMetres) {
        if (!Double.isFinite(distanceMetres) || distanceMetres < 0.0) {
            throw new IllegalArgumentException(
                    "distanceMetres must be finite and non-negative, got " + distanceMetres);
        }
        if (rangeMetres <= 0 || distanceMetres >= rangeMetres) {
            return 0;
        }
        return (int) Math.round(1000.0 * (1.0 - distanceMetres / rangeMetres));
    }

    /**
     * How much of a radiated strength survives being off the emitter's boresight.
     *
     * <p>Falls linearly from full on the axis to the tuning's edge fraction at the arc's half
     * width, and to nothing outside it.
     *
     * @param aspectDegrees the angle off the boresight, non-negative
     * @param arcDegrees the emitter's full cone width in its current mode
     * @param edgeStrengthPermille the fraction surviving at the arc's edge, 0 to 1000
     * @return the surviving fraction in permille, 0 to 1000
     */
    public static int aspectFalloffPermille(
            double aspectDegrees, int arcDegrees, int edgeStrengthPermille) {
        if (!Double.isFinite(aspectDegrees) || aspectDegrees < 0.0) {
            throw new IllegalArgumentException(
                    "aspectDegrees must be finite and non-negative, got " + aspectDegrees);
        }
        requirePermille(edgeStrengthPermille, "edgeStrengthPermille");
        if (arcDegrees <= 0) {
            return 0;
        }
        if (arcDegrees >= 360) {
            return 1000;
        }
        double halfWidth = arcDegrees / 2.0;
        if (aspectDegrees > halfWidth) {
            return 0;
        }
        double fraction = aspectDegrees / halfWidth;
        double surviving = 1000.0 - fraction * (1000.0 - edgeStrengthPermille);
        return (int) Math.max(0L, Math.min(1000L, Math.round(surviving)));
    }

    /**
     * The interference one emitter lands on one affected hull.
     *
     * @param radiatedPermille what the emitter is radiating at source
     * @param rangeFalloffPermille what survives the distance
     * @param aspectFalloffPermille what survives the aspect
     * @return the landed interference in permille, 0 to 1000
     */
    public static int landedPermille(
            int radiatedPermille, int rangeFalloffPermille, int aspectFalloffPermille) {
        requirePermille(radiatedPermille, "radiatedPermille");
        requirePermille(rangeFalloffPermille, "rangeFalloffPermille");
        requirePermille(aspectFalloffPermille, "aspectFalloffPermille");
        long landed = (long) radiatedPermille * rangeFalloffPermille / 1000L;
        landed = landed * aspectFalloffPermille / 1000L;
        return (int) Math.max(0L, Math.min(1000L, landed));
    }

    /**
     * How two emitters' interference on the same hull combines.
     *
     * <p>Diminishing rather than additive: each source reduces what is left of a clean signal
     * rather than adding to a total, so a hull surrounded by six jammers is heavily interfered with
     * and never more than completely interfered with. Addition with a clamp would make the sixth
     * jammer free and the fourth one the last that mattered, which is a balance cliff rather than a
     * physical one.
     *
     * @param accumulatedPermille the interference already combined, 0 to 1000
     * @param additionalPermille another source's landed interference, 0 to 1000
     * @return the combined interference in permille, 0 to 1000
     */
    public static int combine(int accumulatedPermille, int additionalPermille) {
        requirePermille(accumulatedPermille, "accumulatedPermille");
        requirePermille(additionalPermille, "additionalPermille");
        long clean = (1000L - accumulatedPermille) * (1000L - additionalPermille) / 1000L;
        return (int) Math.max(0L, Math.min(1000L, 1000L - clean));
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
