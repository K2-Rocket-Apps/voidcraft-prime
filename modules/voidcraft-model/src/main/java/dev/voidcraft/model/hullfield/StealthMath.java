package dev.voidcraft.model.hullfield;

import java.util.Objects;

/**
 * Camouflage and cloak arithmetic (ADR-0148 D5): how hard the engines are leaning on the field, whether it holds,
 * and how much of a sensor return it takes away. Pure and engine-agnostic.
 *
 * <p><b>Load, not speed.</b> A field is rated for an engine load ({@link CloakTuning#stableThrustNewtons()} per
 * working device). Load is the thrust the ship's engines delivered last tick over that rating, in thousandths. Up to
 * {@link #CLEAN_LOAD_PERMILLE} the field is clean; from there to {@link #RATED_LOAD_PERMILLE} it stays up but the
 * ship gets steadily easier to detect; above the rating it is straining and breaks after the device's grace; above
 * {@link #BREAK_LOAD_PERMILLE} it breaks at once. A ship coasting at any speed puts no load on it.
 */
public final class StealthMath {

    /** Below this load a field is clean. */
    public static final int CLEAN_LOAD_PERMILLE = 400;

    /** The device rating: above it a field is straining. */
    public static final int RATED_LOAD_PERMILLE = 1000;

    /** Above this load a field breaks at once. */
    public static final int BREAK_LOAD_PERMILLE = 1250;

    /** How much concealment a field keeps at its rated load, as a share of its zero-load concealment. */
    public static final double RATED_CONCEALMENT_SHARE = 0.55;

    /** How long a shot from a camouflaged ship spoils its concealment: 3 s. */
    public static final int FIRE_EXPOSURE_TICKS = 60;

    /** Concealment a shot's exposure takes away, in thousandths of the field's own. */
    public static final int FIRE_EXPOSURE_PERMILLE = 600;

    /** How long a hit on a stealthed ship shows a disturbance: 0.5 s. */
    public static final int HIT_DISTORTION_TICKS = 10;

    /** Concealment a hit's disturbance takes away, in thousandths of the field's own. */
    public static final int HIT_DISTORTION_PERMILLE = 300;

    private StealthMath() {
    }

    /** How a field is holding under its load. */
    public enum Stability {
        /** Under {@link #CLEAN_LOAD_PERMILLE}. */
        CLEAN,
        /** Up to the rating. */
        STRAINED,
        /** Over the rating: it breaks once the grace runs out. */
        UNSTABLE,
        /** Over {@link #BREAK_LOAD_PERMILLE}: it breaks now. */
        BREAKING
    }

    /**
     * Engine load on a field.
     *
     * @param thrustNewtons the thrust the ship's engines delivered, newtons
     * @param ratingNewtons the summed rating of its working devices, newtons
     * @return thousandths of the rating; {@code Integer.MAX_VALUE} with no rating
     */
    public static int loadPermille(double thrustNewtons, double ratingNewtons) {
        double thrust = Double.isFinite(thrustNewtons) ? Math.max(0.0, thrustNewtons) : 0.0;
        if (!(ratingNewtons > 0.0) || !Double.isFinite(ratingNewtons)) {
            return thrust > 0.0 ? Integer.MAX_VALUE : 0;
        }
        double permille = thrust * 1000.0 / ratingNewtons;
        return permille >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.round(permille);
    }

    /**
     * The stability band of a load.
     *
     * @param loadPermille thousandths of the rating
     * @return the band
     */
    public static Stability stabilityOf(int loadPermille) {
        if (loadPermille > BREAK_LOAD_PERMILLE) {
            return Stability.BREAKING;
        }
        if (loadPermille > RATED_LOAD_PERMILLE) {
            return Stability.UNSTABLE;
        }
        if (loadPermille > CLEAN_LOAD_PERMILLE) {
            return Stability.STRAINED;
        }
        return Stability.CLEAN;
    }

    /**
     * The field's stability as the console shows it: 1000 clean, falling with load to 0 at the break load.
     *
     * @param loadPermille thousandths of the rating
     * @return permille
     */
    public static int stabilityPermille(int loadPermille) {
        if (loadPermille <= CLEAN_LOAD_PERMILLE) {
            return 1000;
        }
        if (loadPermille >= BREAK_LOAD_PERMILLE) {
            return 0;
        }
        return (int) Math.round(1000.0 * (BREAK_LOAD_PERMILLE - loadPermille)
                / (BREAK_LOAD_PERMILLE - CLEAN_LOAD_PERMILLE));
    }

    /**
     * How much of a sensor return the field takes away now.
     *
     * @param mode the field's mode
     * @param active whether the field is up (only an {@link StealthPhase#ACTIVE} field conceals)
     * @param tuning the best working device's class
     * @param loadPermille the engine load
     * @param overheated whether a device is at or above its warning heat
     * @param fireExposureTicksLeft ticks left of a shot's exposure
     * @param hitDistortionTicksLeft ticks left of a hit's disturbance
     * @return permille, {@code [0, 999]}
     */
    public static int concealmentPermille(
            StealthMode mode, boolean active, CloakTuning tuning, int loadPermille, boolean overheated,
            int fireExposureTicksLeft, int hitDistortionTicksLeft) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(tuning, "tuning");
        if (mode == StealthMode.OFF || !active) {
            return 0;
        }
        double base = tuning.concealmentPermille(mode);
        double share;
        if (loadPermille <= CLEAN_LOAD_PERMILLE) {
            share = 1.0;
        } else if (loadPermille <= RATED_LOAD_PERMILLE) {
            double t = (double) (loadPermille - CLEAN_LOAD_PERMILLE) / (RATED_LOAD_PERMILLE - CLEAN_LOAD_PERMILLE);
            share = 1.0 - t * (1.0 - RATED_CONCEALMENT_SHARE);
        } else {
            double t = Math.min(1.0, (double) (loadPermille - RATED_LOAD_PERMILLE)
                    / (BREAK_LOAD_PERMILLE - RATED_LOAD_PERMILLE));
            share = RATED_CONCEALMENT_SHARE * (1.0 - t);
        }
        if (overheated) {
            share *= 0.75;
        }
        if (fireExposureTicksLeft > 0) {
            share *= (1000 - FIRE_EXPOSURE_PERMILLE) / 1000.0;
        }
        if (hitDistortionTicksLeft > 0) {
            share *= (1000 - HIT_DISTORTION_PERMILLE) / 1000.0;
        }
        return (int) Math.max(0, Math.min(999, Math.round(base * share)));
    }

    /**
     * The polarization a mode allows, as a share of normal capacity.
     *
     * @param mode the requested or running mode
     * @param phase the field's phase
     * @return 1.0 with no field, 0.5 in camouflage, 0.0 in a cloak
     */
    public static double polarizationFactor(StealthMode mode, StealthPhase phase) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
        if (!phase.drawsPower()) {
            return 1.0;
        }
        return switch (mode) {
            case OFF -> 1.0;
            case CAMOUFLAGE -> 0.5;
            case CLOAK -> 0.0;
        };
    }

    /**
     * Whether weapons may fire.
     *
     * @param mode the field's mode
     * @param phase its phase
     * @return false in a cloak from ENGAGING to the end of DISENGAGING, and in RECOVERY after any field
     */
    public static boolean weaponsMayFire(StealthMode mode, StealthPhase phase) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
        if (phase == StealthPhase.RECOVERY) {
            return false;
        }
        return mode != StealthMode.CLOAK || !phase.drawsPower();
    }
}
