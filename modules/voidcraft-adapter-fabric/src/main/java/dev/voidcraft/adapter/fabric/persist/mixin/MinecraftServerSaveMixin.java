package dev.voidcraft.adapter.fabric.persist.mixin;

import dev.voidcraft.adapter.fabric.persist.WorldSaves;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** After the world's chunks are saved, Voidcraft's own stores are flushed ({@link WorldSaves}). */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerSaveMixin {

    @Inject(method = "saveAllChunks", at = @At("RETURN"))
    private void voidcraft$flushStoresAfterTheWorld(boolean suppressLog, boolean flush, boolean forced,
            CallbackInfoReturnable<Boolean> info) {
        WorldSaves.saved();
    }
}
