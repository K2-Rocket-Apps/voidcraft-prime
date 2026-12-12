package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.CollisionWarning;
import dev.voidcraft.domain.collision.HelmCollisionWatch;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Issue #685 (E3): the Helm warning's ground probe over the world's own blocks. It reads only chunks already loaded
 * ({@code hasChunkAt}), so it never loads one, and answers an unloaded cell as {@link CollisionWarning.Ground#UNKNOWN}.
 * Ships live in the shipyard, so a world cell is terrain. Above or below the build limits is open air. Game thread.
 */
public final class WorldTerrainProbe implements HelmCollisionWatch.TerrainProbe {

    private final MinecraftServer server;

    /** @param server the server whose levels are probed */
    public WorldTerrainProbe(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public List<CollisionWarning.Sample> probe(DimensionKey dimension, WorldPoint from, WorldVector direction,
            double length, int samples) {
        ServerLevel level = level(dimension);
        if (level == null || samples <= 0 || !(length > 0)) {
            return List.of();
        }
        int count = Math.min(samples, CollisionWarning.MAX_SAMPLES);
        List<CollisionWarning.Sample> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            double distance = length * i / count;
            WorldPoint at = from.plus(direction.scaled(distance));
            BlockPos pos = BlockPos.containing(at.x(), at.y(), at.z());
            CollisionWarning.Ground ground;
            if (pos.getY() < level.getMinBuildHeight() || pos.getY() >= level.getMaxBuildHeight()) {
                ground = CollisionWarning.Ground.CLEAR;
            } else if (!level.hasChunkAt(pos)) {
                ground = CollisionWarning.Ground.UNKNOWN;
            } else {
                BlockState state = level.getBlockState(pos);
                ground = state.getCollisionShape(level, pos).isEmpty()
                        ? CollisionWarning.Ground.CLEAR : CollisionWarning.Ground.SOLID;
            }
            out.add(new CollisionWarning.Sample(distance, ground));
            if (ground != CollisionWarning.Ground.CLEAR) {
                break;
            }
        }
        return out;
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel each : server.getAllLevels()) {
            if (each.dimension().location().toString().equals(dimension.toString())) {
                return each;
            }
        }
        return null;
    }
}
