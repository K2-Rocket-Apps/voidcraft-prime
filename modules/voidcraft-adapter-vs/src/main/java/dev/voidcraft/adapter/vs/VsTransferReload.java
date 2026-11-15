package dev.voidcraft.adapter.vs;

import java.util.Objects;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.valkyrienskies.core.impl.game.ships.ShipPhysicsData;
import org.valkyrienskies.core.impl.shadow.Hg;

/** One game-thread native frame, scoped to the owned dimension transfer. ADR-0163. */
public final class VsTransferReload {
    private record Pending(long engineId, String dimension) { }
    private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();

    private VsTransferReload() { }

    /** Arms the next destination body creation for this engine identity on this server thread. */
    public static void arm(long engineId, String dimension) {
        if (PENDING.get() != null) { throw new IllegalStateException("native transfer reload already pending"); }
        PENDING.set(new Pending(engineId, Objects.requireNonNull(dimension, "dimension")));
    }

    /** Removes only the matching operation's pending compatibility hook. */
    public static void disarm(long engineId) {
        Pending pending = PENDING.get();
        if (pending != null && pending.engineId() == engineId) { PENDING.remove(); }
    }

    /** Clears this server thread's pending hook on shutdown. */
    public static void stop() { PENDING.remove(); }

    /**
     * Called by the mixin as the destination body's creation frame is built: true exactly once, on the arming
     * server thread, for the armed engine identity and dimension, after which the hook is spent.
     */
    public static boolean claim(long engineId, String dimension) {
        Pending pending = PENDING.get();
        if (pending == null) {
            return false;
        }
        if (pending.engineId() != engineId || !pending.dimension().equals(dimension)) {
            org.slf4j.LoggerFactory.getLogger("voidcraft/planet").info("PLANET-RELOAD body {} in {} is not the armed "
                    + "transfer {} in {}", engineId, dimension, pending.engineId(), pending.dimension());
            return false;
        }
        org.slf4j.LoggerFactory.getLogger("voidcraft/planet").info("PLANET-RELOAD repaired body {} in {}", engineId,
                dimension);
        PENDING.remove();
        return true;
    }

    static Hg complete(long engineId, String dimension, Hg pose, ShipPhysicsData motion) {
        Pending pending = PENDING.get();
        if (pending == null || pending.engineId() != engineId || !pending.dimension().equals(dimension)) {
            return pose;
        }
        // FC contains correct native velocities, but FN initializes the body from its zero-velocity pose.
        // Populate that same creation frame, once. Never issue another move or overwrite a later physics result.
        Hg complete = new Hg(new Vector3d(pose.b), new Quaterniond(pose.c),
                new Vector3d(motion.getLinearVelocity()), new Vector3d(motion.getAngularVelocity()));
        PENDING.remove();
        return complete;
    }
}
