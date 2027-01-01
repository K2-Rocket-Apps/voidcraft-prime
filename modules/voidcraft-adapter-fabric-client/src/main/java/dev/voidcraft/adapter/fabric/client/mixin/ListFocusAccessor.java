package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.gui.components.AbstractSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Visible list rows share the bounds vanilla uses when selecting a world, server or resource pack. */
@Mixin(AbstractSelectionList.class)
public interface ListFocusAccessor {
    @Accessor("y0")
    int voidcraft$top();

    @Accessor("y1")
    int voidcraft$bottom();

    @Accessor("itemHeight")
    int voidcraft$height();

    @Invoker("getRowTop")
    int voidcraft$row(int index);
}
