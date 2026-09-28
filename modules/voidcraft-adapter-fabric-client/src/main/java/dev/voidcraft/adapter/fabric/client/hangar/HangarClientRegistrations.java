package dev.voidcraft.adapter.fabric.client.hangar;

import dev.voidcraft.adapter.fabric.hangar.HangarRegistrations;
import net.minecraft.client.gui.screens.MenuScreens;

/** Binds the hangar console's panel to its menu (ADR-0076). */
public final class HangarClientRegistrations {

    private HangarClientRegistrations() {
    }

    /** Called once from the client entry point. */
    public static void registerAll() {
        MenuScreens.register(HangarRegistrations.menuType(), HangarScreen::new);
    }
}
