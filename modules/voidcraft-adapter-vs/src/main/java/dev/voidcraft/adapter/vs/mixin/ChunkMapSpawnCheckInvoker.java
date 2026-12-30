package dev.voidcraft.adapter.vs.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lets {@link ChunkMapSpawnCheckMixin}'s verify mode ask the game's own, package-private method. */
@Mixin(ChunkMap.class)
public interface ChunkMapSpawnCheckInvoker {

    /**
     * @param pos a chunk
     * @return what the method, with every mixin in it, answers
     */
    @Invoker("anyPlayerCloseEnoughForSpawning")
    boolean voidcraft$anyPlayerCloseEnoughForSpawning(ChunkPos pos);
}
