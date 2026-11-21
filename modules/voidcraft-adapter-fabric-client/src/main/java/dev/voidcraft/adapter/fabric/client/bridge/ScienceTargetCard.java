package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Science console's target card (Issue #505, ADR-0135 Amendment 3): the designated contact as the Tactical
 * console's Target page draws it, small: its disclosed hull, or the class glyph, turning in its shield shell, then who
 * it is, the lock and its range and closing rate. Every value is the Target page's own fold of this seat's report
 * ({@link TargetPageModel}), so the two consoles cannot disagree.
 */
final class ScienceTargetCard {

    /** The card's width, GUI pixels. */
    static final int WIDTH = 104;

    private static final HoloTank TANK = new HoloTank();
    private static final ClientHoloFrame FRAME = new ClientHoloFrame();

    private ScienceTargetCard() {
    }

    /**
     * @param graphics the console's graphics, in GUI pixels
     * @param minecraft the client
     * @param x the card's left edge
     * @param y its top edge
     * @param height its height
     * @param config the viewer's settings
     */
    static void draw(GuiGraphics graphics, Minecraft minecraft, int x, int y, int height, AccessibilityConfig config) {
        double unit = minecraft.getWindow().getGuiScale();
        TacticalHoloFrame f = FRAME.gather(graphics, minecraft, unit, config, TANK, ClientHoloFrame.Uses.TARGET_CARD);
        HoloPen pen = f.pen;
        try {
            pen.panel(x, y, WIDTH, height, Component.translatable("voidcraft.tactical.holo.target"), HoloPen.VIOLET);
            int lines = f.designated == null ? 0 : 3;
            int lineHeight = 10;
            HoloLayout.Box picture = new HoloLayout.Box(x + 2, y + 11, WIDTH - 4,
                    Math.max(24, height - 13 - lines * lineHeight));
            HoloTargetPage.hologram(TANK, 0.0, f, picture, false);
            if (f.designated != null) {
                int textX = x + 5;
                int textY = picture.bottom() + 1;
                int rgb = f.relationRgb(f.designated.relation().orElse(null));
                pen.fitted(Component.empty().append(TacticalHoloFrame.tokenLabel(f.designated)).append(" ")
                        .append(Component.translatable(OverlayKeys.relationKey(f.designated.relation().orElse(null)))),
                        textX, textY, WIDTH - 10, rgb, HoloPen.LEFT);
                pen.fitted(f.lockWord(), textX, textY + lineHeight, WIDTH - 10, f.lockRgb(), HoloPen.LEFT);
                TargetPageModel.Readings readings = f.target.readings();
                pen.fitted(Component.empty().append(f.brief(readings.range())).append("  ")
                        .append(f.brief(readings.closing())), textX, textY + lineHeight * 2, WIDTH - 10,
                        HoloPen.TEXT, HoloPen.LEFT);
            }
            pen.flushText();
        } finally {
            pen.reset();
        }
    }
}
