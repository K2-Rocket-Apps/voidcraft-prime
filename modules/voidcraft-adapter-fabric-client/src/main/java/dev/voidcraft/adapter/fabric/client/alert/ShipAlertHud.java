package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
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

    /** The HUD panel's width in GUI pixels, when every alert in it fits. */
    public static final int WIDTH = 220;
    /** As wide as it may grow for a longer one ("WARP BUBBLE BREACHED - VESSEL IN SLIPSTREAM" was cut at 220). */
    static final int MOST = 330;
    /** Half of what the warp strip takes at the middle of the top edge, with room to spare, in the game's pixels. */
    private static final int STRIP_HALF = 132;
    /** Just under the warp strip and its line of speed, in the game's pixels. */
    static final int STRIP_BOTTOM = 52;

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
        if (dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer.lit()
                || dev.voidcraft.adapter.fabric.client.fighter.FighterPilot.active()) {
            // A lit seat rig carries the same list on its status strip (ADR-0131 D8): drawn here as well it would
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
            int widest = ShipAlertDrawing.widest(client.font, frame);
            int width = width(widest, screenWidth);
            ShipAlertDrawing.draw(graphics, client.font, frame, screenWidth - width - MARGIN,
                    top(widest, screenWidth, factor, WarpClient.stripShown()), width, true);
        } finally {
            graphics.pose().popPose();
        }
    }

    /**
     * @param widest what the longest alert needs, GUI pixels
     * @param screen the screen's width
     * @return the panel's width: grown for a long alert, and never off the screen
     */
    static int width(int widest, int screen) {
        return Math.min(Math.max(WIDTH, Math.min(widest, MOST)), screen - 2 * MARGIN);
    }

    /**
     * @param widest what the longest alert needs, in the panel's own pixels
     * @param screen the screen's width, in the same
     * @param factor how many of the game's GUI pixels one of them is: the strip is drawn in the game's
     * @param strip whether the warp strip is there
     * @return the panel's top edge: in the corner, or under the warp strip when it does not fit beside it
     */
    static int top(int widest, int screen, float factor, boolean strip) {
        int room = screen / 2 - (int) Math.ceil(STRIP_HALF / factor) - MARGIN;
        return !strip || width(widest, screen) <= room ? MARGIN : (int) Math.ceil(STRIP_BOTTOM / factor);
    }
}
