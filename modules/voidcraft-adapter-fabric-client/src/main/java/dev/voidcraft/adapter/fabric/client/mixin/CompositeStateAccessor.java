package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Plan section 14.4: the texture shard of a render type's state. */
@Mixin(RenderType.CompositeState.class)
public interface CompositeStateAccessor {

    /** @return the state's texture shard */
    @Accessor("textureState")
    RenderStateShard.EmptyTextureStateShard voidcraft$textureState();
}
