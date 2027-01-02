package dev.voidcraft.client.personal;

import dev.voidcraft.client.personal.WeaponMotion.Feel;
import dev.voidcraft.client.personal.WeaponMotion.Pose;

/**
 * The first-person motion of a held weapon (ADR-0149): pure arithmetic from a {@link WeaponMotion.Pose} to how far
 * the weapon is from where {@link PhaserHold} rests it. Every term is a smooth function of a channel that is itself
 * smooth, so the result is too.
 */
public final class PersonalWeaponPose {

    /** The heaviest shot the recoil is scaled against (the rifle's maximum). */
    public static final double FULL_RECOIL_ENERGY = 22.0;

    private PersonalWeaponPose() {
    }

    /**
     * The motion on top of where {@link PhaserHold} places the weapon. Translations are view blocks; rotations are
     * degrees about the grip (pitch raises the muzzle, yaw turns it left, roll turns the top left).
     *
     * @param x right, blocks
     * @param y up, blocks
     * @param z toward the viewer, blocks
     * @param pitch degrees, about x
     * @param yaw degrees, about y
     * @param roll degrees, about z
     */
    public record Offset(double x, double y, double z, double pitch, double yaw, double roll) {
    }

    /**
     * How hard a shot kicks.
     *
     * @param energy the shot's energy, EU
     * @return the strength {@link WeaponMotion#fire} takes
     */
    public static double kick(double energy) {
        return Math.min(1.25, Math.max(0.0, energy) / FULL_RECOIL_ENERGY + 0.25);
    }

    /**
     * The first-person motion.
     *
     * @param feel the weapon
     * @param p the motion
     * @return the offset
     */
    public static Offset firstPerson(Feel feel, Pose p) {
        boolean heavy = feel == Feel.HEAVY;
        double aim = smooth(clamp01(p.aim()));
        double steady = 1.0 - 0.82 * aim;
        double free = 1.0 - clamp01(p.brace());
        double sprint = clamp01(p.sprint()) * free;
        double carry = PhaserHold.carry(feel, p);
        double down = 1.0 - clamp01(p.raise());

        // One stride is two steps: across once, up and down twice, the weapon a little behind the feet.
        double stride = p.walk() * steady * feel.bob * (1.0 + 0.8 * sprint);
        double swing = Math.sin(p.phase() - 0.25) * stride;
        double step = -Math.cos(2.0 * p.phase() - 0.6) * stride;
        double breath = p.life() * steady;
        double shake = p.rumble() * (0.6 * Math.sin(1.9 * p.time()) + 0.3 * Math.sin(3.1 * p.time()));
        double recoil = p.kick() * (1.0 - 0.5 * aim);
        double climb = p.climb() * (1.0 - 0.6 * aim);
        double pan = p.pan() * steady;
        double tilt = p.tilt() * steady;
        double lift = p.lift() * steady;
        double lean = p.lean() * steady;

        double x = 0.013 * swing - 0.0036 * pan - 0.007 * lean + 0.05 * p.trip() - (heavy ? 0.045 : 0.06) * sprint
                - 0.05 * carry + 0.0018 * Math.sin(0.047 * p.time()) * breath;
        double y = -0.6 * down + 0.008 * step + 0.045 * lift + 0.0028 * tilt
                + 0.0035 * Math.sin(0.078 * p.time()) * breath - (heavy ? 0.04 : 0.10) * sprint - 0.04 * carry
                - 0.02 * p.crouch() - (heavy ? 0.07 : 0.12) * p.reload() + 0.0016 * shake;
        double z = feel.kickBlocks * recoil + 0.02 * p.rumble() + (heavy ? 0.035 * sprint - 0.013 * aim : 0.0);
        // Steps and heat turn a weapon that hangs free. Braced, its muzzle stays on the look.
        double pitch = -40.0 * down + feel.climbDegrees * climb + (heavy ? -4.0 : 25.0) * sprint
                + (heavy ? 0.0 : 4.0 * clamp01(p.heat()) * free) + 0.45 * step * free + tilt + 3.0 * lift
                + 0.22 * Math.sin(0.071 * p.time()) * breath - (heavy ? 5.8 : 0.0) * p.reload()
                + 0.8 * p.rumble() + 0.22 * shake;
        double yaw = 16.0 * down + (heavy ? 9.0 : 20.0) * sprint + 0.8 * swing * free + pan + 5.0 * p.flick()
                + 0.9 * p.twist() * (1.0 - 0.6 * aim);
        double roll = -1.0 * Math.sin(p.phase() - 0.6) * stride * free + 0.35 * Math.sin(0.05 * p.time()) * breath
                - 0.65 * pan - 1.8 * lean + 25.0 * p.trip() - (heavy ? 14.0 : 30.0) * p.reload()
                + 1.6 * p.twist() * (1.0 - 0.6 * aim);
        if (heavy) {
            roll -= 10.0 * sprint;
        } else if (feel == Feel.RIFLE) {
            // On the move a rifle swings into its carry: muzzle to the left, canted, more at a sprint.
            yaw += 28.0 * carry + 14.0 * sprint;
            roll += 14.0 * carry + 16.0 * sprint;
        }
        return new Offset(x, y, z, pitch, yaw, roll);
    }

    static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
