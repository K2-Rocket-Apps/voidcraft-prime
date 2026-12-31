package dev.voidcraft.adapter.fabric.client.bridge;

import net.minecraft.client.gui.screens.Screen;

/**
 * Which open screens are station consoles.
 *
 * <p>The corner HUDs — the ship alert list and the Science contact plot — are drawn by the in-game
 * HUD pass, which runs before a screen draws, so under an open console they showed through the
 * panel's translucent background and beside it as ghost text, repeating what the console's own alert
 * strip already says. A console is the operator's whole view while it is open; the HUDs make way,
 * exactly as the corner readout already did for the Tactical console's overlay view.
 */
public final class ConsoleScreens {

    private ConsoleScreens() {
    }

    /**
     * @param screen the open screen, may be null
     * @return whether it is one of the station consoles or the external-view instrument
     */
    public static boolean isConsole(Screen screen) {
        return screen instanceof HelmConsoleScreen
                || screen instanceof EngineeringConsoleScreen
                || screen instanceof TacticalConsoleScreen
                || screen instanceof TacticalHoloScreen
                || screen instanceof ScienceConsoleScreen
                || screen instanceof CaptainConsoleScreen
                || screen instanceof DamageControlConsoleScreen
                || screen instanceof OperationsConsoleScreen
                || screen instanceof TractorHoloScreen
                || screen instanceof BridgeViewportScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenConsoleScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.computer.ComputerStationScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.automation.AutomationConsoleScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.defense.DefenseConsoleScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.transporter.TransporterConsoleScreen
                || screen instanceof dev.voidcraft.adapter.fabric.client.computer.LumenOverlayScreen;
    }

    /**
     * Whether the open screen is a console that aims the ship's tractor beams (ADR-0119: Operations designates for
     * the beams), so that its seat hears its own designation (tractor v2's SEEK).
     *
     * @param screen the open screen, may be null
     * @return whether it is the Operations console, old or new
     */
    public static boolean aimsTractors(Screen screen) {
        return screen instanceof OperationsConsoleScreen || screen instanceof TractorHoloScreen;
    }
}
