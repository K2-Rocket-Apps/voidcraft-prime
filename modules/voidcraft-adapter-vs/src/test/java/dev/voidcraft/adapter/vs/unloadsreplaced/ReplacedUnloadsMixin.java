package dev.voidcraft.adapter.vs.unloadsreplaced;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Stands for a mod that unloads chunks its own way, for {@code ChunkMapUnloadPaceContractTest}. The mods in the test
 * resources under {@code mods} name it.
 */
@Mixin(ChunkMap.class)
abstract class ReplacedUnloadsMixin {

    @Shadow @Final private LongSet toDrop;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;

    /**
     * Takes up every chunk at once and saves none.
     *
     * @author a test
     * @reason so that both calls Voidcraft looks for in the engine's method are there, but mean something else
     */
    @Overwrite
    private void processUnloads(BooleanSupplier hasMoreTime) {
        int most = Math.max(toDrop.size(), 1);
        LongIterator waiting = toDrop.iterator();
        for (int i = 0; i < most && waiting.hasNext(); i++) {
            long chunk = waiting.nextLong();
            pendingUnloads.put(chunk, updatingChunkMap.remove(chunk));
            waiting.remove();
        }
    }
}
