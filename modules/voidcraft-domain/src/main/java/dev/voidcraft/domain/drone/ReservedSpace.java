package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;

/**
 * Ship-local space, to the exact block fraction, that a drone's body must stay out of: another body, the stretch of
 * route another drone has claimed, or a bay in use. Whole cells would be too coarse for a body: a drone waiting
 * beside it would already stand inside.
 */
public record ReservedSpace(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

    public ReservedSpace {
        if (!(minX <= maxX && minY <= maxY && minZ <= maxZ) || !Double.isFinite(minX + minY + minZ)
                || !Double.isFinite(maxX + maxY + maxZ)) {
            throw new IllegalArgumentException("a reserved space needs ordered finite corners");
        }
    }

    static ReservedSpace of(BlockRegion region) {
        return new ReservedSpace(region.min().x(), region.min().y(), region.min().z(),
                region.max().x() + 1.0, region.max().y() + 1.0, region.max().z() + 1.0);
    }

    /** Everything a body touches on a straight flight. */
    static ReservedSpace swept(ModelPoint from, ModelPoint to, DroneAirframeBounds body) {
        return new ReservedSpace(Math.min(from.x(), to.x()) - body.radius(),
                Math.min(from.y(), to.y()) - body.below(), Math.min(from.z(), to.z()) - body.radius(),
                Math.max(from.x(), to.x()) + body.radius(), Math.max(from.y(), to.y()) + body.above(),
                Math.max(from.z(), to.z()) + body.radius());
    }

    BlockCell corner() {
        return new BlockCell((int) Math.floor(minX), (int) Math.floor(minY), (int) Math.floor(minZ));
    }
}
