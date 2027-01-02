package dev.voidcraft.adapter.fabric.client.profile;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Placeholder: the drawing session replaces this with the overlay's editor. */
final class OverlayEditor extends Screen {
    private final ProfileHud owner;

    OverlayEditor(ProfileHud owner) {
        super(Component.translatable("voidcraft.tps.edit"));
        this.owner = owner;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
