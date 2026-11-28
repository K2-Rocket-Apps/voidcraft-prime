package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * One cloaking device class's numbers (Issue #548, ADR-0148).
 *
 * <p>There is no speed limit here. A device is rated for an engine load: the thrust a ship's engines may deliver
 * while it keeps the field clean ({@link #stableThrustNewtons}). Load is the ship's committed thrust over the summed
 * rating of its working devices, so the same burn that is quiet for a capital device on a corvette breaks a light
 * device on a frigate.
 *
 * @param grade the class
 * @param stableThrustNewtons the thrust one device keeps a field stable under
 * @param camouflageWatts what one device draws in camouflage
 * @param cloakWatts what one device draws in a full cloak
 * @param camouflageConcealmentPermille how much of a sensor return camouflage takes away at zero load
 * @param cloakConcealmentPermille how much of a sensor return a full cloak takes away at zero load
 * @param engageTicks how long a field takes to come up once shields are down
 * @param disengageTicks how long a field takes to drop
 * @param recoveryTicks how long weapons and shields stay locked after a field drops
 * @param unstableGraceTicks how long a field may run over its rating before it breaks
 * @param heat the device's heat ladder
 */
public record CloakTuning(
        ComponentGrade grade,
        double stableThrustNewtons,
        int camouflageWatts,
        int cloakWatts,
        int camouflageConcealmentPermille,
        int cloakConcealmentPermille,
        int engageTicks,
        int disengageTicks,
        int recoveryTicks,
        int unstableGraceTicks,
        HullFieldHeat heat) {

    /** A light device: cheap, a low rating. */
    public static final CloakTuning LIGHT = new CloakTuning(
            ComponentGrade.LIGHT, 1.5e6, 30, 60, 600, 900, 60, 40, 100, 40,
            new HullFieldHeat(5, 6, 500, 800, 1000));

    /** A standard device. */
    public static final CloakTuning STANDARD = new CloakTuning(
            ComponentGrade.STANDARD, 6.0e6, 80, 160, 650, 930, 60, 40, 100, 40,
            new HullFieldHeat(5, 6, 500, 800, 1000));

    /** A capital device: a high rating at a very high draw. */
    public static final CloakTuning CAPITAL = new CloakTuning(
            ComponentGrade.CAPITAL, 4.0e7, 300, 600, 700, 960, 60, 40, 100, 40,
            new HullFieldHeat(5, 6, 500, 800, 1000));

    /** A supercapital device (ADR-0174): holds a cloak against 240 MN of thrust, at 2,000 W. */
    public static final CloakTuning SUPERCAPITAL = new CloakTuning(
            ComponentGrade.SUPERCAPITAL, 2.4e8, 1_000, 2_000, 720, 970, 80, 50, 140, 50,
            new HullFieldHeat(10, 12, 1_000, 1_600, 2_000));

    /** A strategic device (ADR-0174): 1.2 GN stable thrust, 980‰ concealment, at 6,000 W. */
    public static final CloakTuning STRATEGIC = new CloakTuning(
            ComponentGrade.STRATEGIC, 1.2e9, 3_000, 6_000, 740, 980, 100, 60, 180, 60,
            new HullFieldHeat(20, 24, 2_000, 3_200, 4_000));

    public CloakTuning {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(heat, "heat");
        if (!(Double.isFinite(stableThrustNewtons) && stableThrustNewtons > 0.0)) {
            throw new IllegalArgumentException("stable thrust must be positive, got " + stableThrustNewtons);
        }
        if (camouflageWatts <= 0 || cloakWatts <= 0) {
            throw new IllegalArgumentException("device draws must be positive");
        }
        if (camouflageConcealmentPermille < 0 || camouflageConcealmentPermille >= cloakConcealmentPermille
                || cloakConcealmentPermille >= 1000) {
            throw new IllegalArgumentException("concealment must satisfy 0 <= camouflage < cloak < 1000");
        }
        if (engageTicks <= 0 || disengageTicks <= 0 || recoveryTicks < 0 || unstableGraceTicks <= 0) {
            throw new IllegalArgumentException("device timings must be positive");
        }
    }

    /**
     * The tuning of one class.
     *
     * @param grade the class
     * @return {@link #LIGHT}, {@link #STANDARD} or {@link #CAPITAL}
     */
    public static CloakTuning forGrade(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }

    /**
     * What one device draws in a mode.
     *
     * @param mode the mode
     * @return watts; zero when the mode is off
     */
    public int drawWatts(StealthMode mode) {
        return switch (Objects.requireNonNull(mode, "mode")) {
            case OFF -> 0;
            case CAMOUFLAGE -> camouflageWatts;
            case CLOAK -> cloakWatts;
        };
    }

    /**
     * How much of a sensor return a mode takes away at zero load.
     *
     * @param mode the mode
     * @return permille; zero when the mode is off
     */
    public int concealmentPermille(StealthMode mode) {
        return switch (Objects.requireNonNull(mode, "mode")) {
            case OFF -> 0;
            case CAMOUFLAGE -> camouflageConcealmentPermille;
            case CLOAK -> cloakConcealmentPermille;
        };
    }
}
