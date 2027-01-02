package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Lets the pad's cursor be the pointer the game draws its screens for, so that they light and explain what is under
 * it.
 */
@Mixin(MouseHandler.class)
public interface MousePointerAccessor {
    @Accessor("xpos")
    void voidcraft$x(double x);

    @Accessor("ypos")
    void voidcraft$y(double y);
}
