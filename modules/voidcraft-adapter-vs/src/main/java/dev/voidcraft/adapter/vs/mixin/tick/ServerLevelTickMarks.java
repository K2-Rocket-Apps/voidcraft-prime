package dev.voidcraft.adapter.vs.mixin.tick;

import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Carries {@code ServerLevel} to {@link dev.voidcraft.adapter.vs.profile.VsTickWeaver} once Valkyrien Skies 2's
 * mixins are in it. It adds nothing itself: the plugin marks the engine's {@code postTick} at the tail of each level's
 * tick for the tick overlay.
 */
@Mixin(value = ServerLevel.class, priority = Integer.MAX_VALUE)
abstract class ServerLevelTickMarks {
}
