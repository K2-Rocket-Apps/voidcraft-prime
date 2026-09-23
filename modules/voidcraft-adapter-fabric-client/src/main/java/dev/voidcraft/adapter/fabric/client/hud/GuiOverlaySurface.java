package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockTracker;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The real screen behind {@link TacticalOverlayPanel.Surface}: the engine's rectangles and text, and
 * the lock component's own ring ({@link LockIndicator#renderRing}).
 *
 * <p>Rebound rather than rebuilt, as {@code ContactPlotSurface} is: the game hands every frame a new
 * {@link GuiGraphics}, and keeping one surface is what keeps drawing the overlay allocation-free.
 */
public final class GuiOverlaySurface implements TacticalOverlayPanel.Surface {

    private GuiGraphics graphics;
    private Font font;

    /**
     * A surface bound to one frame's graphics.
     *
     * @param graphics the surface to draw on
     * @param font the font for text
     */
    public GuiOverlaySurface(GuiGraphics graphics, Font font) {
        bind(graphics, font);
    }

    /**
     * Points this surface at another frame's graphics.
     *
     * @param graphics the surface to draw on
     * @param font the font for text
     * @return this surface
     */
    public GuiOverlaySurface bind(GuiGraphics graphics, Font font) {
        this.graphics = Objects.requireNonNull(graphics, "graphics");
        this.font = Objects.requireNonNull(font, "font");
        return this;
    }

    @Override
    public void fill(int left, int top, int right, int bottom, int argb) {
        graphics.fill(left, top, right, bottom, argb);
    }

    @Override
    public void text(Component text, int x, int y, int argb) {
        graphics.drawString(font, text, x, y, argb, true);
    }

    @Override
    public int width(Component text) {
        return font.width(text);
    }

    @Override
    public Component clip(Component text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = String.valueOf('…');
        String cut = font.plainSubstrByWidth(text.getString(), Math.max(0, maxWidth - font.width(ellipsis)));
        return Component.literal(cut + ellipsis);
    }

    @Override
    public void lockRing(int centreX, int centreY, int radius, LockTracker.Track track, long tick,
            AccessibilityConfig config) {
        LockIndicator.renderRing(graphics, centreX, centreY, radius, track, tick, config);
    }
}
