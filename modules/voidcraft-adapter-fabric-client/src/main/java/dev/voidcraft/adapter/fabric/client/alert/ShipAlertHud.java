package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Issue #161's combat HUD: the ship-level alert state and the highest-priority alerts, for a player
 * standing on a ship and not at a console.
 *
 * <p>Modelled on {@code ShieldImpactHud}: a HUD overlay for the ship the viewer is actually aboard,
 * drawn from nothing but what the server sent. It draws only when the ship is not nominal or an
 * alert is live, in the top-right corner clear of the hotbar, the crosshair and the shield impact
 * status line, so the crew can still see the bridge they are meant to be reacting on.
 */
public final class ShipAlertHud {

    /** The HUD panel's width in GUI pixels. */
    public static final int WIDTH = 220;

    private static final int MARGIN = 6;

    private static final ShipAlertPresentation PRESENTATION = new ShipAlertPresentation();

    private ShipAlertHud() {
    }

    /** Registers the overlay. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(ShipAlertHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.options.hideGui) {
            return;
        }
        if (ConsoleScreens.isConsole(client.screen)) {
            // A console's own alert strip shows this list, filtered to the seat; drawn here as well
            // it sat behind and beside the panel as ghost text (ConsoleScreens).
            return;
        }
        if (dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer.lit()) {
            // A lit seat rig carries the same list on its status strip (ADR-0126 D8): drawn here as well it would
            // sit over the canopy's overlay.
            return;
        }
        Optional<ShipAlertBoard.Display> display = ShieldImpactClientState.aboard(client.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, ShipAlertBoard.HUD_DISPLAY_CAP));
        if (display.isEmpty() || display.get().quiet()) {
            return;
        }
        ShipAlertPresentation.Frame frame =
                PRESENTATION.frame(display.get(), AccessibilityHolder.get(), ShipAlertClientState.tick());
        // ADR-0094: at the size it has at GUI scale 2 at most, anchored to the scaled screen's right edge.
        float factor = HudLayout.push(graphics);
        try {
            int screenWidth = (int) Math.floor(graphics.guiWidth() / factor);
            int width = Math.min(WIDTH, screenWidth - 2 * MARGIN);
            ShipAlertDrawing.draw(graphics, client.font, frame, screenWidth - width - MARGIN, MARGIN, width, true);
        } finally {
            graphics.pose().popPose();
        }
    }
}
