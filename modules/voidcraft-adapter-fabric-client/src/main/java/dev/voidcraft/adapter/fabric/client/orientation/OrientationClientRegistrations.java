package dev.voidcraft.adapter.fabric.client.orientation;

import dev.voidcraft.adapter.fabric.orientation.OrientationChoices;
import dev.voidcraft.adapter.fabric.orientation.OrientationRegistrations;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;

/** Binds the orientation dialog's screen, and tells a builder the dialog exists. */
public final class OrientationClientRegistrations {

    private OrientationClientRegistrations() {
    }

    /** Called once from the client entry point. */
    public static void registerAll() {
        MenuScreens.register(OrientationRegistrations.menuType(), OrientationScreen::new);
        ItemTooltipCallback.EVENT.register((stack, context, lines) -> {
            if (stack.getItem() instanceof BlockItem item
                    && OrientationChoices.facingOf(item.getBlock().defaultBlockState()).isPresent()) {
                lines.add(Component.translatable("voidcraft.orientation.tooltip").withStyle(ChatFormatting.GRAY));
            }
        });
    }
}
