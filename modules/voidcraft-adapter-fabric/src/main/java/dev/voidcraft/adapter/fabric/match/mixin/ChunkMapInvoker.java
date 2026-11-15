package dev.voidcraft.adapter.fabric.match.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Whether a chunk is held anywhere the chunk map keeps one, for Issue #315's shipyard purge (ADR-0124 D7): loaded or
 * loading, visible, or queued to unload. A chunk queued to unload is saved after it leaves the queue, so a region file
 * deleted while one of its chunks is still queued would be written again.
 */
@Mixin(ChunkMap.class)
public interface ChunkMapInvoker {

    @Invoker("getUpdatingChunkIfPresent")
    ChunkHolder voidcraft$getUpdatingChunkIfPresent(long chunk);

    @Accessor("visibleChunkMap")
    Long2ObjectLinkedOpenHashMap<ChunkHolder> voidcraft$visibleChunkMap();

    @Accessor("pendingUnloads")
    Long2ObjectLinkedOpenHashMap<ChunkHolder> voidcraft$pendingUnloads();

    @Accessor("toDrop")
    LongSet voidcraft$toDrop();
}
