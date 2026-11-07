package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Plan section 14.4: a render type's state, so the dissolve can draw the same texture with its own shader. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType")
public interface CompositeRenderTypeInvoker {

    /** @return the render type's composite state */
    @Invoker("state")
    RenderType.CompositeState voidcraft$state();
}
