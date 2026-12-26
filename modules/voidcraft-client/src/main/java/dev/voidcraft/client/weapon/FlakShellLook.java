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
 * @param sideJets whether a muzzle brake throws side jets (capital and up)
 * @param smokeTicks how long the muzzle smoke lingers
 * @param muzzleGlow the world-space glow the flash throws around the muzzle, metres
 * @param colours the muzzle flash's colours
 */
public record FlakShellLook(ComponentGrade grade, double bodyLength, double bodyRadius, double tracerLength,
        double tracerWidth, double haloSize, int tracerRgb, int tailRgb, int flashTicks, double flashLength,
        double flashWidth, int flashPetals, boolean sideJets, int smokeTicks, double muzzleGlow, FlashColours colours) {

    /** Beyond this the shell's body is not drawn, only its tracer and halo. */
    public static final double BODY_METRES = 96.0;

    /** Beyond this only the halo is drawn. */
    public static final double TRACER_METRES = 256.0;

    /**
     * A muzzle flash's colours, 0xRRGGBB, from the bore out.
     *
     * @param core the white-hot middle of the flame
     * @param star the star across the bore
     * @param flame the flame itself
     * @param jet what the muzzle brake throws to the sides
     * @param petal the petals thrown off at an angle
     * @param halo the glow round the star
     */
    public record FlashColours(int core, int star, int flame, int jet, int petal, int halo) {
    }

    private static final FlashColours POWDER = new FlashColours(0xFFFFF0, 0xFFF4D0, 0xFFE6A0, 0xFFC060,
            0xFFB050, 0xFF9A40);

    private static final FlakShellLook LIGHT = new FlakShellLook(ComponentGrade.LIGHT, 0.45, 0.09, 6.0, 0.09,
            0.45, 0xFFF4C0, 0xFFB050, 2, 18.0, 8.0, 4, false, 10, 1.6, POWDER);
    private static final FlakShellLook STANDARD = new FlakShellLook(ComponentGrade.STANDARD, 0.65, 0.13, 9.0, 0.12,
            0.65, 0xFFE49A, 0xFF8A30, 3, 26.0, 12.0, 5, false, 16, 2.4, POWDER);
    private static final FlakShellLook CAPITAL = new FlakShellLook(ComponentGrade.CAPITAL, 0.95, 0.19, 14.0, 0.16,
            0.95, 0xFFD480, 0xFF5E1C, 4, 38.0, 17.0, 6, true, 24, 3.6, POWDER);
    /** ADR-0174: a heavier shell on a violet flame: deep, since three sheets of it add up, round a small hot core. */
    private static final FlakShellLook SUPERCAPITAL = new FlakShellLook(ComponentGrade.SUPERCAPITAL, 1.2, 0.24, 18.0,
            0.2, 1.25, 0xFFE2C4, 0xB45CFF, 5, 48.0, 21.0, 7, true, 30, 4.6,
            new FlashColours(0xFFF4E4, 0xFFF0E0, 0x7424C0, 0xE0A0FF, 0xFFA04C, 0xA860FF));
    /** ADR-0174: the biggest shell on a ship: the longest tracer and flame, both the class's cyan. */
    private static final FlakShellLook STRATEGIC = new FlakShellLook(ComponentGrade.STRATEGIC, 1.55, 0.31, 24.0,
            0.26, 1.65, 0xF2FFFF, 0x38C8FF, 6, 60.0, 26.0, 8, true, 38, 6.0,
            new FlashColours(0xF4FFFF, 0xF4FFFF, 0x1C78A8, 0x90ECFF, 0xFFB458, 0x3CB8F0));

    public FlakShellLook {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(colours, "colours");
    }

    /**
     * @param grade the class
     * @return its look
     */
    public static FlakShellLook of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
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
