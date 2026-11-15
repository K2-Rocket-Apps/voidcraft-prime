package dev.voidcraft.adapter.vs.mixin;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.voidcraft.adapter.vs.serialization.VsActiveChunksSerialization;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0127: the pinned VS mapper hook applies to both logical sides before the first ship snapshot. */
@Mixin(targets = "org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil", remap = false)
public abstract class VsActiveChunksSerializationMixin {

    @Inject(method = "configureMapper", at = @At("RETURN"), remap = false)
    private void voidcraft$canonicalActiveChunks(ObjectMapper mapper, CallbackInfo callback) {
        VsActiveChunksSerialization.register(mapper);
    }
}
