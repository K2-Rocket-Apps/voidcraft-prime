package dev.voidcraft.adapter.fabric.client.mixin;

import java.util.List;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * ADR-0159: the Bug Recorder's detailed scope reads a console menu's synced status slots, the values vanilla sync
 * already put on the client, to record each one's before and after. Read only.
 */
@Mixin(AbstractContainerMenu.class)
public interface AbstractContainerMenuBugRecorderAccessor {

    /** @return the menu's data slots */
    @Accessor("dataSlots")
    List<DataSlot> voidcraft$dataSlots();
}
