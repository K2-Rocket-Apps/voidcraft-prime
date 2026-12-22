package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.vs.ChunkUnloadPace;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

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

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;hasNext()Z", remap = false))
    private boolean voidcraft$whileThereIsRoom(boolean another) {
        return another && ChunkUnloadPace.room(pendingUnloads.size()) > 0;
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", remap = false))
    private int voidcraft$saveSomeWhateverTheTime(int excess) {
        return Math.max(excess, ChunkUnloadPace.savedWhateverTheTime(pendingUnloads.size(), toDrop.size()));
    }
}
