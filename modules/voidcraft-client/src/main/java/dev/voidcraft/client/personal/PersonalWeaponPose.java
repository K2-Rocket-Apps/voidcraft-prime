package dev.voidcraft.client.personal;

import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.Objects;

/**
 * The procedural animation of a held phaser (ADR-0149): pure arithmetic from a few clocks and blends to a pose, so
 * every motion is continuous (nothing snaps between poses) and testable with no game running.
 *
 * <p>The first-person pose is a translation (blocks) and a rotation (degrees) applied on top of the hand's resting
 * position; the third-person pose is the two arms' rotations (radians) the model is given. Both read the same clocks,
 * which a client keeps from what it already knows: when the weapon came to hand, how far the holder is into aiming
 * (vanilla's use action, which every client sees), the last committed shot it was told of and its energy, and the
 * holder's own movement.
 */
public final class PersonalWeaponPose {

    /** Ticks a pistol takes to come up; a rifle takes longer. */
    public static final double PISTOL_EQUIP_TICKS = 8.0;

    /** Ticks a rifle takes to come up. */
    public static final double RIFLE_EQUIP_TICKS = 12.0;

    /** Ticks a cell swap takes, end to end. */
    public static final double SWAP_TICKS = 20.0;

    /** Ticks a setting change's twist takes. */
    public static final double SETTING_TICKS = 6.0;

    /** The heaviest shot the recoil is scaled against (the rifle's maximum). */
    public static final double FULL_RECOIL_ENERGY = 22.0;

    private PersonalWeaponPose() {
    }

    /**
     * What drives the pose this frame.
     *
     * @param family pistol or rifle
     * @param ticksSinceEquip ticks since it came to hand, with the partial tick
     * @param aim 0 (hip) to 1 (aimed), already smoothed
     * @param ticksSinceShot ticks since the last committed shot, with the partial tick; large for none
     * @param shotEnergy that shot's energy, EU
     * @param walkPhase the holder's walk cycle, radians
     * @param walk 0 (still) to 1 (walking)
     * @param sprint 0 to 1, smoothed
     * @param crouch 0 to 1, smoothed
     * @param heat 0 (cold) to 1 (at its trip line)
     * @param tripped 0 to 1, smoothed, while it vents after tripping
     * @param ticksSinceSwap ticks since a cell swap began; large for none
     * @param ticksSinceSetting ticks since the setting changed; large for none
     * @param time a free-running clock in ticks, for idle sway
     */
    public record Inputs(PersonalWeaponFamily family, double ticksSinceEquip, double aim, double ticksSinceShot,
            double shotEnergy, double walkPhase, double walk, double sprint, double crouch, double heat,
            double tripped, double ticksSinceSwap, double ticksSinceSetting, double time) {
        public Inputs {
            Objects.requireNonNull(family, "family");
        }
    }

    /**
     * A first-person offset.
     *
     * @param x right, blocks
     * @param y up, blocks
     * @param z toward the viewer, blocks
     * @param pitch degrees, about x
     * @param yaw degrees, about y
     * @param roll degrees, about z
     * @param cellOut 0 (seated) to 1 (out of the weapon), for drawing the cell during a swap
     */
    public record Offset(double x, double y, double z, double pitch, double yaw, double roll, double cellOut) {
    }

    /**
     * Third-person arm angles, radians, in the model's own convention (x pitches the arm forward when negative).
     *
     * @param rightX right arm pitch
     * @param rightY right arm yaw
     * @param leftX left arm pitch
     * @param leftY left arm yaw
     */
    public record Arms(double rightX, double rightY, double leftX, double leftY) {
    }

    /**
     * The first-person pose.
     *
     * @param in the inputs
     * @return the offset
     */
    public static Offset firstPerson(Inputs in) {
        boolean rifle = in.family() == PersonalWeaponFamily.RIFLE;
        double equipTicks = rifle ? RIFLE_EQUIP_TICKS : PISTOL_EQUIP_TICKS;
        double raise = easeOutCubic(clamp01(in.ticksSinceEquip() / equipTicks));
        double aim = smooth(clamp01(in.aim()));
        double steady = 1.0 - 0.7 * aim;
        double kick = recoil(in.ticksSinceShot()) * Math.min(1.25, in.shotEnergy() / FULL_RECOIL_ENERGY + 0.25)
                * (rifle ? 1.25 : 1.0);
        double sprint = clamp01(in.sprint()) * (1.0 - aim);
        double trip = clamp01(in.tripped());
        double swap = swapCurve(in.ticksSinceSwap());
        double twist = in.ticksSinceSetting() < SETTING_TICKS ? Math.sin(Math.PI * in.ticksSinceSetting()
                / SETTING_TICKS) : 0.0;

        double x = (rifle ? -0.46 : -0.52) * aim + 0.05 * trip + 0.012 * Math.sin(in.walkPhase()) * in.walk()
                * steady - 0.06 * sprint;
        double y = -0.6 * (1.0 - raise) + (rifle ? 0.07 : 0.09) * aim + 0.014 * Math.sin(2.0 * in.walkPhase())
                * in.walk() * steady + 0.004 * Math.sin(in.time() * 0.08) * steady - 0.10 * sprint
                - 0.02 * clamp01(in.crouch()) - 0.12 * swap;
        double z = 0.10 * kick + 0.04 * aim;
        double pitch = -40.0 * (1.0 - raise) + 7.0 * kick + 25.0 * sprint + 4.0 * clamp01(in.heat()) * (1.0 - aim);
        double yaw = 20.0 * sprint + 8.0 * twist;
        double roll = 0.6 * Math.sin(in.time() * 0.05) * steady + 25.0 * trip - 30.0 * swap;
        return new Offset(x, y, z, pitch, yaw, roll, cellOut(in.ticksSinceSwap()));
    }

    /**
     * The third-person arms, from the head's pitch and yaw so an aimed weapon follows the look.
     *
     * @param in the inputs
     * @param headPitch the head's pitch, radians
     * @param headYaw the head's yaw relative to the body, radians
     * @return the arms
     */
    public static Arms thirdPerson(Inputs in, double headPitch, double headYaw) {
        boolean rifle = in.family() == PersonalWeaponFamily.RIFLE;
        double aim = smooth(clamp01(in.aim()));
        double kick = recoil(in.ticksSinceShot()) * Math.min(1.25, in.shotEnergy() / FULL_RECOIL_ENERGY + 0.25)
                * (rifle ? 0.35 : 0.25);
        double sprint = clamp01(in.sprint()) * (1.0 - aim);
        double swap = swapCurve(in.ticksSinceSwap());
        double raise = easeOutCubic(clamp01(in.ticksSinceEquip() / (rifle ? RIFLE_EQUIP_TICKS : PISTOL_EQUIP_TICKS)));
        // Aimed: the shooting arm points down the look; held: a low ready.
        double aimedRight = headPitch - Math.PI / 2.0;
        double readyRight = rifle ? -0.95 : -0.55;
        double rightX = lerp(readyRight, aimedRight, aim) * raise + 0.6 * sprint + kick * -1.0 + 0.4 * swap;
        double rightY = lerp(rifle ? -0.25 : -0.1, headYaw - 0.1, aim);
        double leftX;
        double leftY;
        if (rifle) {
            // Both hands on the rifle, the support hand forward under the barrel.
            leftX = lerp(-1.1, headPitch - Math.PI / 2.0 + 0.1, aim) * raise + 0.6 * sprint + kick * -1.0
                    + 0.5 * swap;
            leftY = lerp(0.55, headYaw + 0.5, aim);
        } else {
            // A one-handed pistol: the free hand comes up to cup the grip only to aim.
            leftX = lerp(0.0, headPitch - Math.PI / 2.0 + 0.15, aim) * raise + 0.9 * swap;
            leftY = lerp(0.0, headYaw + 0.45, aim);
        }
        return new Arms(rightX, rightY, leftX, leftY);
    }

    /**
     * The recoil envelope: a fast rise and a softer settle, zero before a shot and gone a second after.
     *
     * @param ticks ticks since the shot
     * @return 0..1
     */
    public static double recoil(double ticks) {
        if (!(ticks >= 0.0) || ticks > 20.0) {
            return 0.0;
        }
        return Math.min(1.0, 1.35 * (1.0 - Math.exp(-ticks * 2.4)) * Math.exp(-ticks / 3.0));
    }

    /** How far through a cell swap the weapon is lowered and tilted: up, hold, back. */
    static double swapCurve(double ticks) {
        if (!(ticks >= 0.0) || ticks >= SWAP_TICKS) {
            return 0.0;
        }
        double t = ticks / SWAP_TICKS;
        if (t < 0.25) {
            return smooth(t / 0.25);
        }
        if (t < 0.75) {
            return 1.0;
        }
        return smooth(1.0 - (t - 0.75) / 0.25);
    }

    /** How far the cell is out of the weapon during a swap: out on the way down, back in before it rises. */
    static double cellOut(double ticks) {
        if (!(ticks >= 0.0) || ticks >= SWAP_TICKS) {
            return 0.0;
        }
        double t = ticks / SWAP_TICKS;
        if (t < 0.25 || t > 0.75) {
            return 0.0;
        }
        return Math.sin(Math.PI * (t - 0.25) / 0.5);
    }

    private static double easeOutCubic(double t) {
        double inverse = 1.0 - t;
        return 1.0 - inverse * inverse * inverse;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
