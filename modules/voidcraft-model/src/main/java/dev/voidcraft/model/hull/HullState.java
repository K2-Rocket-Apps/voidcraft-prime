package dev.voidcraft.model.hull;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;

/**
 * All three samples of a hull in one region publication. The extent covers the whole hull,
 * including unchanged sections. A shape edit may cover only one block of it.
 */
public record HullState(DimensionKey world, HullView view, List<HullPose> poses, int stepsDone, long group,
        double mass, ModelPoint centre, InertiaTensor inertia, Activity activity, int flags, CellBox extent) {

    public HullState {
        Objects.requireNonNull(world);
        Objects.requireNonNull(view);
        Objects.requireNonNull(centre);
        Objects.requireNonNull(inertia);
        Objects.requireNonNull(activity);
        Objects.requireNonNull(extent);
        poses = List.copyOf(poses);
        if (poses.size() != 3 || stepsDone < 0 || stepsDone > 3 || group < 0 || !Double.isFinite(mass) || mass <= 0
                || extent.maxX() - extent.minX() >= 4096 || extent.maxZ() - extent.minZ() >= 4096) {
            throw new IllegalArgumentException("invalid hull publication");
        }
        RegionId region = poses.get(0).region();
        if (!region.world().equals(world) || poses.stream().anyMatch(pose -> !region.equals(pose.region()))) {
            throw new IllegalArgumentException("hull poses belong to different regions");
        }
    }

    /** Bounds of the final sample. Cell maxima are inclusive, so use the far side of the last block. */
    WorldAabb bounds() {
        HullPose pose = poses.get(2);
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            WorldPoint corner = pose.toWorld(new ModelPoint(
                    (i & 1) == 0 ? extent.minX() : extent.maxX() + 1,
                    (i & 2) == 0 ? extent.minY() : extent.maxY() + 1,
                    (i & 4) == 0 ? extent.minZ() : extent.maxZ() + 1));
            minX = Math.min(minX, corner.x());
            minY = Math.min(minY, corner.y());
            minZ = Math.min(minZ, corner.z());
            maxX = Math.max(maxX, corner.x());
            maxY = Math.max(maxY, corner.y());
            maxZ = Math.max(maxZ, corner.z());
        }
        return new WorldAabb(world, new WorldPoint(minX, minY, minZ), new WorldPoint(maxX, maxY, maxZ));
    }
}
