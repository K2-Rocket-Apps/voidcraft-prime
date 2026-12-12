package dev.voidcraft.client.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * How a flak shell and its muzzle flash look, per class (Issue #716): the shell's body, its tracer, and the
 * layered flash at the barrel tip. Pure numbers, so the renderer and its tests read one table.
 *
 * @param grade the class
 * @param bodyLength the shell's length, metres
 * @param bodyRadius the shell's widest radius, metres
 * @param tracerLength the tracer's full length behind the shell, metres
 * @param tracerWidth the tracer's width at the shell, metres
 * @param haloSize the hot glow around the shell's base, metres
 * @param tracerRgb the tracer's hot colour
 * @param tailRgb the tracer's cooling colour
 * @param flashTicks how long the muzzle flash lasts
 * @param flashLength the flash's forward reach, sixteenths of a block
 * @param flashWidth the flash's width, sixteenths of a block
 * @param flashPetals how many flame petals the flash throws
 * @param sideJets whether a muzzle brake throws side jets (capital)
 * @param smokeTicks how long the muzzle smoke lingers
 * @param muzzleGlow the world-space glow the flash throws around the muzzle, metres
 */
public record FlakShellLook(ComponentGrade grade, double bodyLength, double bodyRadius, double tracerLength,
        double tracerWidth, double haloSize, int tracerRgb, int tailRgb, int flashTicks, double flashLength,
        double flashWidth, int flashPetals, boolean sideJets, int smokeTicks, double muzzleGlow) {

    /** Beyond this the shell's body is not drawn, only its tracer and halo. */
    public static final double BODY_METRES = 96.0;

    /** Beyond this only the halo is drawn. */
    public static final double TRACER_METRES = 256.0;

    private static final FlakShellLook LIGHT = new FlakShellLook(ComponentGrade.LIGHT, 0.45, 0.09, 6.0, 0.09,
            0.45, 0xFFF4C0, 0xFFB050, 2, 18.0, 8.0, 4, false, 10, 1.6);
    private static final FlakShellLook STANDARD = new FlakShellLook(ComponentGrade.STANDARD, 0.65, 0.13, 9.0, 0.12,
            0.65, 0xFFE49A, 0xFF8A30, 3, 26.0, 12.0, 5, false, 16, 2.4);
    private static final FlakShellLook CAPITAL = new FlakShellLook(ComponentGrade.CAPITAL, 0.95, 0.19, 14.0, 0.16,
            0.95, 0xFFD480, 0xFF5E1C, 4, 38.0, 17.0, 6, true, 24, 3.6);

    public FlakShellLook {
        Objects.requireNonNull(grade, "grade");
    }

    /**
     * @param grade the class
     * @return its look
     */
    public static FlakShellLook of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            // ADR-0174: the two larger classes share the capital look; their tuning's larger burst scales it.
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> CAPITAL;
        };
    }

    /**
     * The tracer drawn behind a shell that has flown for a while: never longer than the path it has
     * actually flown, so it does not reach back through the turret that fired it.
     *
     * @param flownMetres how far it has come
     * @return the tracer's length, metres
     */
    public double tracerFor(double flownMetres) {
        return Math.max(0.0, Math.min(tracerLength, flownMetres));
    }

    /**
     * The muzzle flash's strength.
     *
     * @param ticksSinceShot ticks since the shot, partial included; negative for none
     * @return 0 to 1
     */
    public double flash(double ticksSinceShot) {
        if (!(ticksSinceShot >= 0.0) || ticksSinceShot >= flashTicks) {
            return 0.0;
        }
        double t = ticksSinceShot / flashTicks;
        return 1.0 - t * t;
    }

    /**
     * The muzzle smoke's opacity.
     *
     * @param ticksSinceShot ticks since the shot; negative for none
     * @return 0 to 0.5
     */
    public double smoke(double ticksSinceShot) {
        if (!(ticksSinceShot >= 1.0) || ticksSinceShot >= smokeTicks) {
            return 0.0;
        }
        return 0.5 * Math.pow(1.0 - ticksSinceShot / smokeTicks, 1.5);
    }
}
