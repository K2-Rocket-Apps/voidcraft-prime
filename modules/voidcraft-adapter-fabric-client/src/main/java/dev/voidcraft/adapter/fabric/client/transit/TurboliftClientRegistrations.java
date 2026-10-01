package dev.voidcraft.adapter.fabric.client.transit;

import dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations;
import net.minecraft.client.gui.screens.MenuScreens;

/** Binds the turbolift car's panel to its menu (Issue #281). */
public final class TurboliftClientRegistrations {

    private TurboliftClientRegistrations() {
    }

    /** Called once from the client entry point. */
    public static void registerAll() {
        MenuScreens.register(TurboliftRegistrations.menuType(), TurboliftScreen::new);
    }
}
