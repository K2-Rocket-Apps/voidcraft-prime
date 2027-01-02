package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The pad's bumpers turn the creative inventory's tabs. */
@Mixin(CreativeModeInventoryScreen.class)
public interface CreativeTabAccessor {
    @Accessor("selectedTab")
    static CreativeModeTab voidcraft$selected() {
        throw new AssertionError("mixed in");
    }

    @Invoker("selectTab")
    void voidcraft$select(CreativeModeTab tab);
}
