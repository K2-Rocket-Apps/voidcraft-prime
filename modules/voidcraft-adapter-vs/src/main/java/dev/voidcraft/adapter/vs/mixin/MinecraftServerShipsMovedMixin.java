package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079 Amendment 6: held crew are placed again once their ship has moved.
 *
 * <p>Valkyrien Skies moves its ships at the end of {@code tickServer}, in a mixin of the default priority, and so does
 * Fabric's end-of-tick event run. Which comes first is the order the mods load in: Fabric's, for players. The higher
 * priority puts this after both.
 */
@Mixin(value = MinecraftServer.class, priority = 2000)
abstract class MinecraftServerShipsMovedMixin {

    @Inject(method = "tickServer", at = @At("TAIL"))
    private void voidcraft$shipsMoved(BooleanSupplier haveTime, CallbackInfo callback) {
        VsHeldCrew.shipsMoved((MinecraftServer) (Object) this);
    }
}
