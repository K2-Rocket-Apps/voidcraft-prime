package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WorldBlockImpactPort.Hit;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The ordinary-terrain part of a shot, shared by the live adapter and its Minecraft geometry tests. */
final class WorldTerrainRaycast {

    private WorldTerrainRaycast() {
    }

    /** The availability predicate must only inspect existing chunks; it must never load or generate one. */
    static Optional<Hit> firstHit(
            BlockGetter level, Predicate<BlockPos> readable, WorldPoint from, WorldPoint to) {
        Vec3 start = new Vec3(from.x(), from.y(), from.z());
        Vec3 end = new Vec3(to.x(), to.y(), to.z());
        return BlockGetter.traverseBlocks(start, end, level, (world, pos) -> {
            // Level.isLoaded is false outside build height too. Such a cell is known empty terrain,
            // not an unreadable chunk. Ships and fields are swept separately and remain hittable here.
            if (world.isOutsideBuildHeight(pos)) {
                return null;
            }
            if (!readable.test(pos)) {
                OptionalDouble entry = cellEntry(start, end, pos);
                if (entry.isEmpty()) {
                    return null;
                }
                double t = entry.getAsDouble();
                Vec3 at = start.lerp(end, t);
                return Optional.of(new Hit(point(at), t, cell(pos), Optional.empty(), false));
            }
            BlockState state = world.getBlockState(pos);
            if (state.isAir()) {
                return null;
            }
            VoxelShape shape = state.getCollisionShape(world, pos);
            if (shape.isEmpty()) {
                return null;
            }
            var clipped = shape.clip(start, end, pos);
            if (clipped == null) {
                return null;
            }
            Vec3 at = clipped.getLocation();
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            return Optional.of(new Hit(point(at), fraction(start, end, at), cell(pos),
                    Optional.of(new BlockTypeId(id.getNamespace(), id.getPath())),
                    state.getDestroySpeed(world, pos) >= 0.0f));
        }, ignored -> Optional.empty());
    }

    /**
     * Inclusive segment/cell entry. AABB.clip excludes exact endpoints and cannot distinguish a
     * start inside the cell from an endpoint-only contact. The expanded DDA visits both cases.
     * A cell touched only while leaving its face at t=0 is behind the shot and does not obstruct it.
     */
    private static OptionalDouble cellEntry(Vec3 start, Vec3 end, BlockPos pos) {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        if (outsideParallel(start.x, dx, pos.getX())
                || outsideParallel(start.y, dy, pos.getY())
                || outsideParallel(start.z, dz, pos.getZ())) {
            return OptionalDouble.empty();
        }
        double enter = Math.max(0.0, Math.max(near(start.x, dx, pos.getX()),
                Math.max(near(start.y, dy, pos.getY()), near(start.z, dz, pos.getZ()))));
        double exit = Math.min(1.0, Math.min(far(start.x, dx, pos.getX()),
                Math.min(far(start.y, dy, pos.getY()), far(start.z, dz, pos.getZ()))));
        return enter <= exit && exit > 0.0 ? OptionalDouble.of(enter) : OptionalDouble.empty();
    }

    private static boolean outsideParallel(double from, double delta, int min) {
        return delta == 0.0 && (from < min || from > min + 1.0);
    }

    private static double near(double from, double delta, int min) {
        return delta == 0.0 ? Double.NEGATIVE_INFINITY
                : Math.min((min - from) / delta, (min + 1.0 - from) / delta);
    }

    private static double far(double from, double delta, int min) {
        return delta == 0.0 ? Double.POSITIVE_INFINITY
                : Math.max((min - from) / delta, (min + 1.0 - from) / delta);
    }

    private static double fraction(Vec3 start, Vec3 end, Vec3 at) {
        Vec3 delta = end.subtract(start);
        return Math.max(0.0, Math.min(1.0, at.subtract(start).dot(delta) / delta.lengthSqr()));
    }

    private static WorldPoint point(Vec3 at) {
        return new WorldPoint(at.x, at.y, at.z);
    }

    private static BlockCell cell(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }
}
