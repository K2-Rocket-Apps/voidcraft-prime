package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.client.schematic.CaptainLayoutMode;
import dev.voidcraft.client.tactical.holo.TacticalLayoutMode;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenBlockEntityRenderer;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenConsoleScreen;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenFullscreenScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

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
        HoloExteriorView.registerAll();
        MenuScreens.register(BridgeRegistrations.helmMenuType(), HelmConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.engineeringMenuType(), EngineeringConsoleScreen::new);
        // Issue #505: the holographic console, or the classic panel it replaces while that is kept (one release).
        MenuScreens.<TacticalConsoleMenu, AbstractContainerScreen<TacticalConsoleMenu>>register(
                BridgeRegistrations.tacticalMenuType(), (menu, inventory, title) ->
                        TacticalLayoutMode.current() == TacticalLayoutMode.CLASSIC
                                ? new TacticalConsoleScreen(menu, inventory, title)
                                : new TacticalHoloScreen(menu, inventory, title));
        MenuScreens.register(BridgeRegistrations.scienceMenuType(), ScienceConsoleScreen::new);
        // The Master Systems Display, or its second drawing behind -Dvoidcraft.captain.layout=holo or H.
        MenuScreens.<CaptainConsoleMenu, CaptainConsoleScreen>register(BridgeRegistrations.captainMenuType(),
                (menu, inventory, title) -> CaptainConsoleScreen.open(CaptainLayoutMode.current(), menu, inventory,
                        title));
        MenuScreens.register(BridgeRegistrations.damageControlMenuType(), DamageControlConsoleScreen::new);
        MenuScreens.register(BridgeRegistrations.viewportMenuType(), BridgeViewportScreen::new);
        MenuScreens.register(BridgeRegistrations.viewscreenMenuType(), ViewscreenFullscreenScreen::new);
        MenuScreens.register(BridgeRegistrations.viewscreenConsoleMenuType(), ViewscreenConsoleScreen::new);
        // Tractor v2: the Operations console is the Tractor console. The ADR-0119 screen stays for one release, behind
        // -Dvoidcraft.tractor.layout=classic, for anything that still clicks it by position.
        MenuScreens.<dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu,
                AbstractContainerScreen<dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu>>register(
                BridgeRegistrations.operationsMenuType(), (menu, inventory, title) ->
                        classicTractorConsole()
                                ? new OperationsConsoleScreen(menu, inventory, title)
                                : new TractorHoloScreen(menu, inventory, new TractorConsoleLink(menu)));
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.viewscreenBlockEntityType(), context -> new ViewscreenBlockEntityRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.helmStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.engineeringStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.tacticalStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.scienceStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.captainStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.damageControlStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.viewscreenConsoleBlockEntityType(), context -> new BridgeMonitorRenderer());
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.operationsStationBlockEntityType(), context -> new BridgeMonitorRenderer());
        // ADR-0148: the Defense Console's face is a live monitor like every other bridge console's.
        BlockEntityRendererRegistry.register(
                BridgeRegistrations.defenseConsoleBlockEntityType(), context -> new BridgeMonitorRenderer());
        // The Master Systems Display's hologram (ADR-0084): its shaders load with every other core
        // shader, and the ship it keeps on the GPU between openings is released when the client leaves.
        HologramShaders.register();
        BridgePrograms.register();
        ClientTickEvents.END_CLIENT_TICK.register(client -> ShipMonitorHull.prune(client.level));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            ShipHologram.release();
            OwnShipHull.release();
            ShipMonitorHull.release();
        }));
    }

    /** The system property that brings back ADR-0119's Operations screen in place of the Tractor console. */
    static final String TRACTOR_LAYOUT_PROPERTY = "voidcraft.tractor.layout";

    /** @return whether this session opens the classic Operations screen */
    static boolean classicTractorConsole() {
        return "classic".equalsIgnoreCase(System.getProperty(TRACTOR_LAYOUT_PROPERTY, "").trim());
    }
}
