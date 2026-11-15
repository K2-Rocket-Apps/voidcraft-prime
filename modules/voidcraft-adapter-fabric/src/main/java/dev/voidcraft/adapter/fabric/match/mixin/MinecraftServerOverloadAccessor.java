package dev.voidcraft.adapter.fabric.match.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the marker vanilla updates after each "Can't keep up!" warning in the server run loop. */
@Mixin(MinecraftServer.class)
public interface MinecraftServerOverloadAccessor {

    @Accessor("lastOverloadWarning")
    long voidcraft$lastOverloadWarning();
}
