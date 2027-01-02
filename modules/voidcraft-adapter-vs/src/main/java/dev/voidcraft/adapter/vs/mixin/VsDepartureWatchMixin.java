package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.vs.VsDepartureWatch;
import dev.voidcraft.adapter.vs.profile.VsServerWork;
import java.util.SortedSet;
import java.util.TreeSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.internal.world.VsiServerShipWorld;
import org.valkyrienskies.core.internal.world.chunks.VsiChunkUnwatchTask;

/**
 * Leaves the chunks of a ship that has just jumped with those who watched her go, for as long as
 * {@link VsDepartureWatch} says. A task that is not carried out is not reported as done either, so the engine makes it
 * again on its next tick; the ship itself is taken from a player only once her last chunk has been.
 */
@Mixin(targets = "org.valkyrienskies.mod.common.world.ChunkManagement", remap = false)
abstract class VsDepartureWatchMixin {

    @ModifyExpressionValue(
            method = "tickChunkLoading",
            at = @At(value = "INVOKE", target = "Lorg/valkyrienskies/core/internal/world/chunks/VsiChunkWatchTasks;"
                    + "component2()Ljava/util/SortedSet;"),
            remap = false)
    private static SortedSet<VsiChunkUnwatchTask> voidcraft$watchHerGo(SortedSet<VsiChunkUnwatchTask> tasks,
            @Local(argsOnly = true) VsiServerShipWorld world) {
        if (tasks.isEmpty() || !VsDepartureWatch.any()) {
            return tasks;
        }
        VsServerWork.voidcraftEnter();
        try {
            SortedSet<VsiChunkUnwatchTask> now = new TreeSet<>(tasks);
            // One that has been deleted is told of only once, so she is never held.
            now.removeIf(task -> VsDepartureWatch.holds(task.getShip().getId())
                    && world.getAllShips().getById(task.getShip().getId()) != null);
            return now;
        } finally {
            VsServerWork.voidcraftLeave();
        }
    }
}
