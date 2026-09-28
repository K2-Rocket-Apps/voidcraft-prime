package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenBlockEntityRenderer;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenConsoleScreen;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenFullscreenScreen;
import net.minecraft.client.gui.screens.MenuScreens;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;

/**
 * Registers the client-side screen factory for each bridge console menu.
 *
 * <p>{@code voidcraft-adapter-fabric} registers the {@code MenuType} instances this class binds a
 * {@link net.minecraft.client.gui.screens.Screen} to; both modules can now see each other for
 * exactly this kind of common-content reference (ADR-0019 amends ADR-0002 Decision D1 for it).
 */
public final class BridgeClientRegistrations {

    private BridgeClientRegistrations() {
    }

    /** Registers every bridge console screen factory. Called once from the client entry point. */
    public static void registerAll() {
        MenuScreens.register(BridgeRegistrations.helmMenuType(), HelmConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.engineeringMenuType(), EngineeringConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.tacticalMenuType(), TacticalConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.scienceMenuType(), ScienceConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.captainMenuType(), CaptainConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.damageControlMenuType(), DamageControlConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.viewportMenuType(), BridgeViewportScreen::new);
        MenuScreens.register(BridgeRegistrations.viewscreenMenuType(), ViewscreenFullscreenScreen::new);
        MenuScreens.register(BridgeRegistrations.viewscreenConsoleMenuType(), ViewscreenConsoleScreen::new);
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.viewscreenBlockEntityType(), context -> new ViewscreenBlockEntityRenderer());
    }
}
