package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.vs.ChunkUnloadPace;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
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
    @Shadow @Final private LongSet toDrop;

    /** Chunks that were taken up and are not saved yet. */
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;

    /** Their saves, and those of chunks that somebody wanted back meanwhile. Its size takes a walk through it. */
    @Shadow @Final private Queue<Runnable> unloadQueue;

    @Unique private int voidcraft$forChunksTakenBack;

    @Inject(method = "processUnloads", at = @At("HEAD"))
    private void voidcraft$countWhatWaits(BooleanSupplier hasMoreTime, CallbackInfo callback) {
        voidcraft$forChunksTakenBack = ChunkUnloadPace.forChunksTakenBack(unloadQueue.size(), pendingUnloads.size());
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;hasNext()Z", remap = false))
    private boolean voidcraft$whileThereIsRoom(boolean another) {
        return another && ChunkUnloadPace.room(pendingUnloads.size() + voidcraft$forChunksTakenBack) > 0;
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", remap = false))
    private int voidcraft$saveSomeWhateverTheTime(int excess) {
        return Math.max(excess, ChunkUnloadPace.savedWhateverTheTime(
                pendingUnloads.size() + voidcraft$forChunksTakenBack, toDrop.size()));
    }
}
