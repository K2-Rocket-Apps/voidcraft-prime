package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Write the requested state once. ToggleKeyMapping.setDown(true) flips every time it is called. */
@Mixin(KeyMapping.class)
public interface PadKeyAccessor {
    @Accessor("isDown")
    void voidcraft$down(boolean held);

    @Accessor("clickCount")
    int voidcraft$clicks();

    @Accessor("clickCount")
    void voidcraft$clicks(int count);
}
