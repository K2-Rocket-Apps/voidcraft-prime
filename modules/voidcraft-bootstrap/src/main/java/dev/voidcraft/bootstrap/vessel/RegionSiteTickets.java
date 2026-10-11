package dev.voidcraft.bootstrap.vessel;

import dev.voidcraft.adapter.fabric.space.SpaceRealizationWorld;
import dev.voidcraft.domain.vessel.SiteTickets;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Keeps the chunks of a vessel's building site loaded while it is being built, with the same timed region ticket
 * slice 2 uses for a realized object (ADR-0109 D7): nothing is persisted, and releasing a chunk is ceasing to renew it.
 */
final class RegionSiteTickets implements SiteTickets {

    private static final int CHUNK_SHIFT = 4;

    private final MinecraftServer server;
    private ServerLevel cachedLevel;
    private SpaceRealizationWorld cachedWorld;

    RegionSiteTickets(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public void renew(DimensionKey dimension, BlockRegion worldBox) {
        ServerLevel level = levelOf(dimension);
        if (level == null) {
            return;
        }
        if (level != cachedLevel) {
            cachedLevel = level;
            cachedWorld = new SpaceRealizationWorld(level);
        }
        for (int cx = worldBox.min().x() >> CHUNK_SHIFT; cx <= worldBox.max().x() >> CHUNK_SHIFT; cx++) {
            for (int cz = worldBox.min().z() >> CHUNK_SHIFT; cz <= worldBox.max().z() >> CHUNK_SHIFT; cz++) {
                cachedWorld.keepResident(cx, cz);
            }
        }
    }

    private ServerLevel levelOf(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().getNamespace().equals(dimension.namespace())
                    && level.dimension().location().getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
