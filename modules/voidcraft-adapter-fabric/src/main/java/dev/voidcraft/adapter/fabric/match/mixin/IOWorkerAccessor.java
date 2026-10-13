package dev.voidcraft.adapter.fabric.match.mixin;

import com.mojang.datafixers.util.Either;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.BitSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The file worker's region storage, its per-region blending cache, and its own task queue, for Issue #315's shipyard
 * purge (ADR-0124 D7): the region cache is touched only from that queue's thread, so the purge closes and deletes a
 * file there, never from the server thread.
 */
@Mixin(IOWorker.class)
public interface IOWorkerAccessor {

    @Accessor("storage")
    RegionFileStorage voidcraft$storage();

    @Accessor("regionCacheForBlender")
    Long2ObjectLinkedOpenHashMap<CompletableFuture<BitSet>> voidcraft$regionCacheForBlender();

    @Invoker("submitTask")
    <T> CompletableFuture<T> voidcraft$submitTask(Supplier<Either<T, Exception>> task);
}
