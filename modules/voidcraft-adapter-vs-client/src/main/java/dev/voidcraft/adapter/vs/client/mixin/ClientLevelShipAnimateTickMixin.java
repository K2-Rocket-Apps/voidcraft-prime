package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.particle.ShipAnimateTickBudget;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.primitives.AABBic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0085 D1: Valkyrien Skies' per-ship ambient-particle pass takes at most vanilla's sample count
 * ({@link ShipAnimateTickBudget}).
 *
 * <p>{@code animateTickVS} is the method Valkyrien Skies' own client mixin adds to
 * {@code ClientLevel}, so this mixin runs after it (priority 1500 against Valkyrien Skies' 1000) and
 * names it unmapped. When a pass would take more samples than the budget, the pass is cancelled and
 * run again with the density that takes exactly the budget. The re-entry flag lets that second call
 * through untouched. It all runs on the render thread, where Valkyrien Skies calls it from
 * {@code ClientLevel.animateTick}.
 */
@Mixin(value = ClientLevel.class, priority = 1500)
public abstract class ClientLevelShipAnimateTickMixin {

    @Unique
    private boolean voidcraft$resampling;

    @Shadow(remap = false)
    private void animateTickVS(AABBic region, double density, boolean showBarriers) {
        throw new AssertionError("shadowed");
    }

    @Inject(method = "animateTickVS", at = @At("HEAD"), cancellable = true, remap = false)
    private void voidcraft$vanillaSampleBudget(AABBic region, double density, boolean showBarriers,
            CallbackInfo callback) {
        if (voidcraft$resampling || region == null) {
            return;
        }
        // ADR-0148 D11: a camouflaged or cloaked ship's own ambient particles (torches, vents, portals) would show
        // where she is to a player outside her. Her region is her shipyard box; its corner is one of her cells.
        if (dev.voidcraft.adapter.vs.client.defense.VsShipHide.hidesBlock((ClientLevel) (Object) this,
                new net.minecraft.core.BlockPos((region.minX() + region.maxX()) / 2,
                        (region.minY() + region.maxY()) / 2, (region.minZ() + region.maxZ()) / 2))) {
            callback.cancel();
            return;
        }
        long volume = ShipAnimateTickBudget.volume(region.minX(), region.minY(), region.minZ(), region.maxX(),
                region.maxY(), region.maxZ());
        double capped = ShipAnimateTickBudget.density(volume, density);
        if (capped >= density) {
            return;
        }
        callback.cancel();
        voidcraft$resampling = true;
        try {
            animateTickVS(region, capped, showBarriers);
        } finally {
            voidcraft$resampling = false;
        }
    }
}
