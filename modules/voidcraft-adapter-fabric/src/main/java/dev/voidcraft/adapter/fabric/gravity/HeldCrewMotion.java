package dev.voidcraft.adapter.fabric.gravity;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * The motion of the server's copy of a player a ship's field holds.
 *
 * <p>The client owns how a player moves, but whatever hurts them makes the server send its own copy's motion, and
 * their client takes it as the push of the blow. That copy stands upright in the world whichever way up she is.
 */
public final class HeldCrewMotion {

    private static final double GRAVITY = 0.08;
    private static final double DRAG = 0.98;
    private static final double SIDEWAYS = 0.91;
    /** What vanilla's gravity leaves of somebody a floor holds up: one tick's fall, never two. */
    private static final double STANDING = -GRAVITY * DRAG;

    private HeldCrewMotion() {
    }

    /**
     * What a blow left them with dies away as it does in the air above her deck, and her gravity never builds up:
     * their client falls for them.
     *
     * @param motion the copy's motion, in the world, blocks a tick
     * @param attitude her attitude, from her axes to the world's
     * @return what is left of it a tick later
     */
    public static Vec3 after(Vec3 motion, Quaterniondc attitude) {
        Vector3d felt = attitude.transformInverse(new Vector3d(motion.x, motion.y, motion.z));
        felt.set(felt.x * SIDEWAYS, felt.y > 0 ? (felt.y - GRAVITY) * DRAG : STANDING, felt.z * SIDEWAYS);
        attitude.transform(felt);
        return new Vec3(felt.x, felt.y, felt.z);
    }

    /**
     * Vanilla's jump, turned to her deck. It sets the way up and pushes who sprints ahead, along the world's axes.
     *
     * @param before the copy's motion before the jump, in the world, blocks a tick
     * @param jumped its motion after it
     * @param look the way they look, in the world
     * @param attitude her attitude, from her axes to the world's
     * @return the motion of a jump up from her deck, ahead the way they look along it
     */
    public static Vec3 jumped(Vec3 before, Vec3 jumped, Vec3 look, Quaterniondc attitude) {
        Vector3d felt = attitude.transformInverse(new Vector3d(before.x, before.y, before.z));
        felt.y = jumped.y;
        Vector3d ahead = attitude.transformInverse(new Vector3d(look.x, look.y, look.z)).mul(1, 0, 1);
        if (ahead.length() > 1e-4) {
            felt.add(ahead.normalize(Math.hypot(jumped.x - before.x, jumped.z - before.z)));
        }
        attitude.transform(felt);
        return new Vec3(felt.x, felt.y, felt.z);
    }
}
