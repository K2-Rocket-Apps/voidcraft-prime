package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.space.ModelPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Shipyard coordinates can exceed float precision by entire blocks. Only offsets from an integer dock are floats. */
final class DroneRenderSamples {
    private Vec3 from;
    private Vec3 to;
    private long receivedAt;
    private int interval = 1;

    static Vector3f offset(BlockPos anchor, ModelPoint model) {
        return new Vector3f((float) (model.x() - anchor.getX()), (float) (model.y() - anchor.getY()),
                (float) (model.z() - anchor.getZ()));
    }

    void receive(Vector3f offset, long tick) {
        // Start from the point last displayed if a new packet arrives in the middle of its predecessor's blend.
        Vec3 next = new Vec3(offset.x, offset.y, offset.z);
        from = to == null ? next : sample(tick, 0);
        interval = (int) Mth.clamp(tick - receivedAt, 1, 2);
        to = next;
        receivedAt = tick;
    }

    Vec3 position(BlockPos anchor, long tick, float partial) {
        Vec3 local = to == null ? Vec3.ZERO : sample(tick, partial);
        return local.add(anchor.getX(), anchor.getY(), anchor.getZ());
    }

    private Vec3 sample(long tick, float partial) {
        return from.lerp(to, Mth.clamp((tick - receivedAt + partial) / interval, 0, 1));
    }
}
