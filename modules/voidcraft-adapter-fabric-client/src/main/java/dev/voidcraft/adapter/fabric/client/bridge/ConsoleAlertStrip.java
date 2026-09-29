package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import java.util.List;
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
 * the HUD never disagree about a colour or a word. It sits outside the panel — below it, or above it
 * when there is more room there — so no station's own layout, each audited for clipping in its own
 * issue, has to move, and it never covers the console: where room is short it shows fewer rows.
 */
public final class ConsoleAlertStrip {

    /** The narrowest the strip is drawn where the screen has room, in GUI pixels. */
    static final int MIN_WIDTH = 280;

    /** The narrowest a strip beside a panel is drawn; below this it is not drawn at all. */
    static final int MIN_SIDE_WIDTH = 150;

    private final ShipAlertPresentation presentation = new ShipAlertPresentation();

    /** The top edge of the strip as last drawn, or {@link Integer#MAX_VALUE} when the last draw drew none. */
    private int lastTop = Integer.MAX_VALUE;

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
        lastTop = Integer.MAX_VALUE;
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        Placement placement = place(graphics.guiWidth(), graphics.guiHeight(), left, top, width, height);
        if (placement.lines() < 2) {
            return;
        }
        int rows = placement.rows();
        Optional<ShipAlertBoard.Display> display = VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, Math.max(1, rows)));
        if (display.isEmpty()) {
            return;
        }
        ShipAlertBoard.Display shown = display.get();
        if (rows == 0) {
            shown = new ShipAlertBoard.Display(shown.scope(), shown.shipLevel(), List.of(),
                    shown.hidden() + shown.rows().size());
        }
        ShipAlertPresentation.Frame frame =
                presentation.frame(shown, AccessibilityHolder.get(), ShipAlertClientState.tick());
        lastTop = placement.yFor(frame);
        ShipAlertDrawing.draw(graphics, minecraft.font, frame, placement.x(), lastTop, placement.width(), true);
    }

    /**
     * The top edge of the strip as last drawn, so a screen that draws words of its own over the view — the
     * Tactical View's overlay — can keep them above it on the next frame.
     *
     * @return the edge in GUI pixels, or {@link Integer#MAX_VALUE} when the last draw drew no strip
     */
    public int lastTop() {
        return lastTop;
    }

    /**
     * Where the strip goes for a console panel, and how many rows fit there.
     *
     * <p>Never over the console. The strip goes where there is more room — below the panel, or above
     * it — and shows as many rows as fit, the rest joining "+n more", rather than covering the
     * panel's own rows: the Issue #161 capture harness found a 640x360 GUI with no room below and
     * the first draft clamping the strip to the top of the screen, over Tactical's title. It is at
     * least {@link #MIN_WIDTH} wide where the screen allows, so a 216-pixel station can still read
     * which reactor; the strip sits outside the panel, so widening it covers nothing of the console.
     * With no room over or under a tall panel on a small GUI, it goes beside the panel instead.
     * Public and pure so the harness draws with this exact arithmetic rather than a copy.
     *
     * @param guiWidth the scaled screen width
     * @param guiHeight the scaled screen height
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param width the panel's width
     * @param height the panel's height
     * @return the placement
     */
    public static Placement place(int guiWidth, int guiHeight, int left, int top, int width, int height) {
        int below = guiHeight - (top + height + 2);
        int above = top - 2;
        boolean under = below >= above;
        int lines = (Math.max(below, above) - 4) / ShipAlertDrawing.ROW_HEIGHT;
        if (lines < 2) {
            // No room over or under — a tall panel on a small GUI. Beside it, then, on the wider side,
            // top-aligned with the panel, rather than leaving that seat with no strip at all.
            int rightRoom = guiWidth - (left + width) - 4;
            int leftRoom = left - 4;
            int side = Math.min(MIN_WIDTH, Math.max(rightRoom, leftRoom));
            if (side >= MIN_SIDE_WIDTH) {
                int x = rightRoom >= leftRoom ? left + width + 2 : left - 2 - side;
                int sideLines = (Math.min(height, guiHeight - top) - 4) / ShipAlertDrawing.ROW_HEIGHT;
                int rows = Math.min(ShipAlertBoard.CONSOLE_DISPLAY_CAP, Math.max(0, sideLines - 2));
                return new Placement(true, x, top, side, sideLines, rows);
            }
        }
        // Header, then rows, then possibly the "+n more" line.
        int rows = Math.min(ShipAlertBoard.CONSOLE_DISPLAY_CAP, Math.max(0, lines - 2));
        int stripWidth = Math.max(width, Math.min(MIN_WIDTH, guiWidth - left - 2));
        return new Placement(under, left, under ? top + height + 2 : top - 2, stripWidth, lines, rows);
    }

    /**
     * A strip's placement.
     *
     * @param below whether it hangs down from {@code edge} (under or beside the panel) rather than up
     * @param x its left edge
     * @param edge the panel-side edge it is anchored to: its top when below, its bottom when above
     * @param width its width
     * @param lines how many text lines fit
     * @param rows how many alert rows it may show
     */
    public record Placement(boolean below, int x, int edge, int width, int lines, int rows) {

        /** @return the top edge for a frame of this many lines */
        public int yFor(ShipAlertPresentation.Frame frame) {
            int drawn = 1 + frame.rows().size() + (frame.hidden() > 0 ? 1 : 0);
            return below ? edge : edge - (drawn * ShipAlertDrawing.ROW_HEIGHT + 4);
        }
    }
}
