package dev.voidcraft.adapter.fabric.client.mixin;

import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Plan section 14.4: the texture a texture shard binds, empty for one that binds none. */
@Mixin(RenderStateShard.EmptyTextureStateShard.class)
public interface TextureStateShardInvoker {

    /** @return the texture, if the shard binds one */
    @Invoker("cutoutTexture")
    Optional<ResourceLocation> voidcraft$texture();
}
