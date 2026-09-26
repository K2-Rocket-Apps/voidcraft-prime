package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Issue #161's alert strip, drawn under every station console so a seated operator sees their own
 * relevant alerts.
 *
 * <p>Which alerts those are was decided on the server: a seated observer's projection carries only
 * the kinds relevant to the domains their role is granted, with the subjects that role may see, and
 * a Captain's carries the overview. The strip draws that, through the same
 * {@link ShipAlertPresentation} and {@link ShipAlertDrawing} the combat HUD uses, so a console and
 * the HUD never disagree about a colour or a word. It sits below the panel rather than inside it so
 * no station's own layout — each audited for clipping in its own issue — has to move; where there is
 * no room below, it sits above.
 */
public final class ConsoleAlertStrip {

    private final ShipAlertPresentation presentation = new ShipAlertPresentation();

    /**
     * Draws the strip for the ship the viewer is aboard.
     *
     * @param graphics the surface
     * @param minecraft the client
     * @param left the console panel's left edge
     * @param top the console panel's top edge
     * @param width the console panel's width
     * @param height the console panel's height
     */
    public void draw(GuiGraphics graphics, Minecraft minecraft, int left, int top, int width, int height) {
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        Optional<ShipAlertBoard.Display> display = VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, ShipAlertBoard.CONSOLE_DISPLAY_CAP));
        if (display.isEmpty()) {
            return;
        }
        ShipAlertPresentation.Frame frame =
                presentation.frame(display.get(), AccessibilityHolder.get(), ShipAlertClientState.tick());
        int lines = 1 + frame.rows().size() + (frame.hidden() > 0 ? 1 : 0);
        int stripHeight = lines * ShipAlertDrawing.ROW_HEIGHT + 4;
        int below = top + height + 2;
        int y = below + stripHeight <= graphics.guiHeight() ? below : Math.max(0, top - stripHeight - 2);
        ShipAlertDrawing.draw(graphics, minecraft.font, frame, left, y, width, true);
    }
}
