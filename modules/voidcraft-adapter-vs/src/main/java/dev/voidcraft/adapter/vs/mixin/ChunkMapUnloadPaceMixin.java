package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.vs.ChunkUnloadPace;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Asks {@link ChunkUnloadPace} how many chunks nobody holds are taken up, and saved, in a tick. The engine's own way
 * can save thousands of them in one tick on a server that is behind.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapUnloadPaceMixin {

    /** Chunks nobody holds that have not been taken up yet. */
    @Shadow @Final @Mutable private LongSet toDrop;

    /** Chunks that were taken up and are not saved yet, those that are still being made included. */
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;

    /** The saves that are ready, also of chunks that somebody wanted back. Its size takes a walk through it. */
    @Shadow @Final private Queue<Runnable> unloadQueue;

    @Unique private final ChunkUnloadPace voidcraft$pace = new ChunkUnloadPace();

    @Inject(method = "processUnloads", at = @At("HEAD"))
    private void voidcraft$countWhatWaits(BooleanSupplier hasMoreTime, CallbackInfo callback) {
        if (toDrop.getClass() == LongOpenHashSet.class) {
            // The engine's own kind of set has no order. While few chunks are taken up a tick, one could wait behind
            // all that come after it, and each tick would search a large table from its start for the few it takes.
            toDrop = new LongLinkedOpenHashSet(toDrop);
        }
        voidcraft$pace.startTick(unloadQueue.size(), pendingUnloads.size());
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;hasNext()Z", remap = false))
    private boolean voidcraft$whileThereIsRoom(boolean another) {
        return another && voidcraft$pace.hasRoom(pendingUnloads.size());
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", remap = false))
    private int voidcraft$saveSomeWhateverTheTime(int excess) {
        return Math.max(excess, voidcraft$pace.savedWhateverTheTime(pendingUnloads.size(), toDrop.size()));
    }
}
