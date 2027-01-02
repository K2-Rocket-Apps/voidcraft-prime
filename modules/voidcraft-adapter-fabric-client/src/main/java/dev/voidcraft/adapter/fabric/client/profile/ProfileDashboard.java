package dev.voidcraft.adapter.fabric.client.profile;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Placeholder: the drawing session replaces this with the dashboard. */
final class ProfileDashboard extends Screen {
    enum Tab { SYSTEMS, SHIPS, PHASES }

    private final ProfileHud owner;
    private final Tab tab;

    ProfileDashboard(ProfileHud owner, Tab tab) {
        super(Component.translatable("voidcraft.tps.details"));
        this.owner = owner;
        this.tab = tab;
    }

    @Override
    public void init() {
        owner.hold(true);
    }

    @Override
    public void removed() {
        owner.hold(false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
