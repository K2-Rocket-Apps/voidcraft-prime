package dev.voidcraft.adapter.fabric.gravity;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;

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

    private HeldCrewMotion() {
    }

    /**
     * @param motion the copy's motion, in the world, blocks a tick
     * @param attitude her attitude, from her axes to the world's
     * @return what is left of it a tick later: here, vanilla's fall through empty air
     */
    public static Vec3 after(Vec3 motion, Quaterniondc attitude) {
        return new Vec3(motion.x * SIDEWAYS, (motion.y - GRAVITY) * DRAG, motion.z * SIDEWAYS);
    }
}
