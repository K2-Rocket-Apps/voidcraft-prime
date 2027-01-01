package dev.voidcraft.trial;

import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;

public final class ShipLevel extends ServerLevel {
    public ShipLevel(MinecraftServer server, ServerLevel host) throws ReflectiveOperationException {
        super(server, Runnable::run, (LevelStorageSource.LevelStorageAccess)
                ShipChunkCache.unique(MinecraftServer.class, LevelStorageSource.LevelStorageAccess.class).get(server),
                new DerivedLevelData(server.getWorldData(), (ServerLevelData) host.getLevelData()),
                host.dimension(), new LevelStem(host.dimensionTypeRegistration(), host.getChunkSource().getGenerator()),
                null, false, host.getSeed(), List.of(), false, null);
    }
    @Override public int getHeight() { return 512; }
    @Override public int getMinBuildHeight() { return 1024; }
}
