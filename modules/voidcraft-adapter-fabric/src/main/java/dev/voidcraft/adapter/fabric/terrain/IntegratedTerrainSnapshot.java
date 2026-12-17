package dev.voidcraft.adapter.fabric.terrain;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** Publishes only the inputs needed to sample base terrain. No Level escapes the server thread. */
public record IntegratedTerrainSnapshot(
        NoiseBasedChunkGenerator generator, LevelHeightAccessor height, RandomState randomState) {
    private static volatile Publication local;

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(IntegratedTerrainSnapshot::publish);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            Publication current = local;
            if (current != null && current.identity() == server) {
                local = null;
            }
        });
    }

    private static void publish(MinecraftServer server) {
        if (server.isDedicatedServer()) {
            return;
        }
        ServerLevel level = server.overworld();
        if (level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator) {
            var snapshot = new IntegratedTerrainSnapshot(generator,
                    LevelHeightAccessor.create(level.getMinBuildHeight(), level.getHeight()),
                    level.getChunkSource().randomState());
            local = new Publication(server, snapshot);
        }
    }

    /** Match the consuming client's integrated server by identity without exposing a server type. */
    public static IntegratedTerrainSnapshot forServer(Object identity) {
        Publication current = local;
        return current != null && current.identity() == identity ? current.snapshot() : null;
    }

    private record Publication(Object identity, IntegratedTerrainSnapshot snapshot) {
    }
}
