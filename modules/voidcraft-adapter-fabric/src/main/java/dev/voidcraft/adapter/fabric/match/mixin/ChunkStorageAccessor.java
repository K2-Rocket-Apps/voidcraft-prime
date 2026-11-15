package dev.voidcraft.adapter.fabric.match.mixin;

import net.minecraft.world.level.chunk.storage.ChunkStorage;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The chunk storage's file worker, for Issue #315's shipyard purge (ADR-0124 D7). */
@Mixin(ChunkStorage.class)
public interface ChunkStorageAccessor {

    @Accessor("worker")
    IOWorker voidcraft$worker();
}
