package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The game's profiler, which {@code LevelRenderer.renderLevel} reads through the level. The viewscreen swaps
 * an active profiler in for one sampled hull-camera pass (ADR-0092), so its diagnostics can say where the
 * pass's time goes on the player's own machine, and puts the game's own back at once.
 */
@Mixin(Minecraft.class)
public interface MinecraftProfilerAccessor {

    @Accessor("profiler")
    ProfilerFiller voidcraft$profiler();

    @Accessor("profiler")
    void voidcraft$setProfiler(ProfilerFiller profiler);
}
