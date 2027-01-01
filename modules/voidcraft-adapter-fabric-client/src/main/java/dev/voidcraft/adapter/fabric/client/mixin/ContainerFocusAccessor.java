package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractContainerScreen.class)
public interface ContainerFocusAccessor {
    @Accessor("leftPos")
    int voidcraft$left();

    @Accessor("topPos")
    int voidcraft$top();

    /** What a click of the mouse with that button and modifier does to a slot. */
    @Invoker("slotClicked")
    void voidcraft$click(Slot slot, int index, int button, ClickType type);
}
