package dev.voidcraft.trial.mixin;

import com.mojang.datafixers.DataFixer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.trial.ShipChunkCache;
import dev.voidcraft.trial.ShipLevel;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkStatusUpdateListener;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
abstract class TrialMixin {
    // This jar is used only on the packaged server. Loom leaves NEW targets in WrapOperation unchanged.
    // Minecraft 1.20.1 intermediary name for EntityStorage.
    @WrapOperation(method = "<init>", at = @At(value = "NEW", target = "net/minecraft/class_5565", remap = false))
    private EntityStorage entities(ServerLevel level, Path path, DataFixer fixer, boolean sync, Executor worker,
            Operation<EntityStorage> original) {
        return level instanceof ShipLevel ? ShipChunkCache.entities() : original.call(level, path, fixer, sync, worker);
    }

    // Minecraft 1.20.1 intermediary name for ServerChunkCache.
    @WrapOperation(method = "<init>", at = @At(value = "NEW", target = "net/minecraft/class_3215", remap = false))
    private ServerChunkCache chunks(ServerLevel level, LevelStorageSource.LevelStorageAccess world, DataFixer fixer,
            StructureTemplateManager structures, Executor executor, ChunkGenerator generator, int view, int simulation,
            boolean sync, ChunkProgressListener progress, ChunkStatusUpdateListener status,
            Supplier<DimensionDataStorage> storage, Operation<ServerChunkCache> original) {
        if (level instanceof ShipLevel) return ShipChunkCache.create(level, fixer);
        return original.call(level, world, fixer, structures, executor, generator, view, simulation, sync, progress,
                status, storage);
    }
}
