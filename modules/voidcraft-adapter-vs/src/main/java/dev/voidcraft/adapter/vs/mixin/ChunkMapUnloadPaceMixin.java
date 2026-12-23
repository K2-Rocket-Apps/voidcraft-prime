package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.ChunkUnloadPace;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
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
 *
 * <p>The game can do without this, so another mod that unloads chunks its own way must not keep it from starting. This
 * mixin has a config of its own for that, which is not required: if Mixin refuses to apply it, Mixin logs why and goes
 * on. It has the last priority so that this is rare. Mixin lets it into a method that another mod has replaced before,
 * and then {@link ChunkUnloadPace#fitsTheEngine} keeps it out of what that mod does and says so.
 */
@Mixin(value = ChunkMap.class, priority = Integer.MAX_VALUE)
abstract class ChunkMapUnloadPaceMixin {

    @Shadow @Final private ServerLevel level;

    /** Chunks nobody holds that have not been taken up yet. */
    @Shadow @Final @Mutable private LongSet toDrop;

    /** Chunks that were taken up and are not saved yet, those that are still being made included. */
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;

    /** The saves that are ready, also of chunks that somebody wanted back. Its size takes a walk through it. */
    @Shadow @Final private Queue<Runnable> unloadQueue;

    @Unique private final ChunkUnloadPace voidcraft$pace = new ChunkUnloadPace();

    /** Only a tick has a pace. A flush, as at a stop, takes up all there is, as the engine means it to. */
    @Unique private boolean voidcraft$inATick;

    @WrapOperation(
            method = "tick(Ljava/util/function/BooleanSupplier;)V",
            at = @At(value = "INVOKE", target =
                    "Lnet/minecraft/server/level/ChunkMap;processUnloads(Ljava/util/function/BooleanSupplier;)V"))
    private void voidcraft$unloadAtAPace(ChunkMap map, BooleanSupplier hasMoreTime, Operation<Void> processUnloads) {
        if (!ChunkUnloadPace.fitsTheEngine()) {
            processUnloads.call(map, hasMoreTime);
            return;
        }
        if (toDrop.getClass() == LongOpenHashSet.class) {
            // The engine's own kind of set has no order. While few chunks are taken up a tick, one could wait behind
            // all that come after it, and each tick would search a large table from its start for the few it takes.
            toDrop = new LongLinkedOpenHashSet(toDrop);
        }
        voidcraft$pace.startTick(unloadQueue.size(), pendingUnloads.size());
        voidcraft$inATick = true;
        try {
            processUnloads.call(map, hasMoreTime);
        } finally {
            // Also when it fails: the server then stops, and that flushes.
            voidcraft$inATick = false;
        }
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;hasNext()Z", remap = false))
    private boolean voidcraft$whileThereIsRoom(boolean another) {
        return another && (!voidcraft$inATick || voidcraft$pace.hasRoom(pendingUnloads.size()));
    }

    @ModifyExpressionValue(
            method = "processUnloads",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", remap = false))
    private int voidcraft$saveSomeWhateverTheTime(int excess) {
        return voidcraft$inATick
                ? Math.max(excess, voidcraft$pace.savedWhateverTheTime(pendingUnloads.size(), toDrop.size())) : excess;
    }

    /**
     * A flush first saves what is loaded, and what has been taken up last. While it waits for chunks that are still
     * being made, somebody can want a chunk back that was taken up. That one is then in neither part, and the engine
     * alone misses it. The pace keeps more chunks taken up, so here the saves that are ready run before all else. That
     * leaves only chunks that are still being made.
     */
    @Inject(method = "saveAllChunks", at = @At("HEAD"))
    private void voidcraft$readySavesFirst(boolean flush, CallbackInfo info) {
        if (flush && ChunkUnloadPace.fitsTheEngine()) {
            for (Runnable save = unloadQueue.poll(); save != null; save = unloadQueue.poll()) {
                save.run();
            }
        }
    }

    /**
     * An autosave goes over all that is loaded in one tick. The engine leaves out what it has taken up to be unloaded,
     * so this leaves out what still waits for that: the pace saves each in its turn. During {@code /save-off} nothing is
     * unloaded, so then a {@code /save-all} has to have them.
     */
    @WrapOperation(
            method = "saveAllChunks",
            at = @At(value = "INVOKE", target =
                    "Lit/unimi/dsi/fastutil/objects/ObjectCollection;forEach(Ljava/util/function/Consumer;)V",
                    remap = false))
    private void voidcraft$leaveWhatWaitsToThePace(ObjectCollection<ChunkHolder> loaded, Consumer<ChunkHolder> save,
            Operation<Void> forEach) {
        boolean paced = ChunkUnloadPace.fitsTheEngine() && !level.noSave();
        forEach.call(loaded, !paced ? save : (Consumer<ChunkHolder>) chunk -> {
            if (!toDrop.contains(chunk.getPos().toLong())) {
                save.accept(chunk);
            }
        });
    }
}
