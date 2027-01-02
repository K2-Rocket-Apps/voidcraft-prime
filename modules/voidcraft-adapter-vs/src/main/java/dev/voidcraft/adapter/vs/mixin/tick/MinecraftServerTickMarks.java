package dev.voidcraft.adapter.vs.mixin.tick;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Carries {@code MinecraftServer} to {@link dev.voidcraft.adapter.vs.profile.VsTickWeaver} once every lower-priority
 * mixin is in it, Valkyrien Skies 2's and Fabric's tick events among them. It adds nothing itself: the plugin marks
 * the server's whole tick and the engine's {@code preTick}, {@code preConnectionTick} and {@code postTick} for the
 * tick overlay. The highest priority, so that no other mod's tick hook lands outside the tick's edges.
 */
@Mixin(value = MinecraftServer.class, priority = Integer.MAX_VALUE)
abstract class MinecraftServerTickMarks {
}
