package dev.voidcraft.adapter.fabric.client.gravity;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * A render ray scoped to the ordinary Minecraft pick, including VS's placement pick. The entity's tick pose
 * stays untouched: reach, world obstruction, entity selection and ship-local placement still belong to the
 * existing Minecraft and VS paths. Client-thread confined, just like the held camera.
 */
public final class CrewGravityPicking {

    private static final ThreadLocal<Scope> ACTIVE = new ThreadLocal<>();

    private CrewGravityPicking() {
    }

    /** Makes the held camera's world ray available only while Minecraft performs its pick. */
    public static Scope enter(Object entity, Vector3dc eye, Quaterniondc rotation, Vec3 tickEye) {
        Vector3d direction = rotation.transform(new Vector3d(0, 0, 1));
        Scope scope = new Scope(entity, new Vec3(eye.x(), eye.y(), eye.z()),
                new Vec3(direction.x(), direction.y(), direction.z()), tickEye, ACTIVE.get());
        ACTIVE.set(scope);
        return scope;
    }

    /** The rendered eye for the picked player, or the ordinary eye for any other call. */
    public static Vec3 eye(Object entity, Vec3 original) {
        Scope scope = ACTIVE.get();
        return scope != null && scope.entity == entity ? scope.eye : original;
    }

    /** The rendered world look, including the ship's roll, for the picked player. */
    public static Vec3 look(Object entity, Vec3 original) {
        Scope scope = ACTIVE.get();
        return scope != null && scope.entity == entity ? scope.look : original;
    }

    /** Keeps vanilla's entity broadphase around the rendered eye instead of the older tick position. */
    public static AABB bounds(Object entity, AABB original) {
        Scope scope = ACTIVE.get();
        return scope != null && scope.entity == entity ? original.move(scope.offset) : original;
    }

    /** Restores the previous pick even if a renderer or another mod throws. */
    public static final class Scope implements AutoCloseable {

        private final Object entity;
        private final Vec3 eye;
        private final Vec3 look;
        private final Vec3 offset;
        private final Scope previous;

        private Scope(Object entity, Vec3 eye, Vec3 look, Vec3 tickEye, Scope previous) {
            this.entity = entity;
            this.eye = eye;
            this.look = look;
            this.offset = eye.subtract(tickEye);
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }
}
