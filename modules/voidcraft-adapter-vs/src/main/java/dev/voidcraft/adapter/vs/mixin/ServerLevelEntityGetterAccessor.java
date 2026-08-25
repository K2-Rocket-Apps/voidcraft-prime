package dev.voidcraft.adapter.vs.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.LevelEntityGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes Minecraft's abortable spatial entity index without exposing it outside the VS adapter. */
@Mixin(ServerLevel.class)
public interface ServerLevelEntityGetterAccessor {

    /** The indexed, AABB-aware entity query used for bounded decompression candidate admission. */
    @Invoker("getEntities")
    LevelEntityGetter<Entity> voidcraft$getEntityIndex();
}
