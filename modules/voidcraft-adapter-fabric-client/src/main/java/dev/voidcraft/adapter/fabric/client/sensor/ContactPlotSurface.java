package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockTracker;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The real screen behind {@link ContactPlotPanel.Surface}: the engine's rectangles and text, and the
 * one lock component's own ring.
 *
 * @param graphics the surface to draw on
 * @param font the font for text
 */
public record ContactPlotSurface(GuiGraphics graphics, Font font) implements ContactPlotPanel.Surface {

    /** @throws NullPointerException if either argument is null */
    public ContactPlotSurface {
        Objects.requireNonNull(graphics, "graphics");
        Objects.requireNonNull(font, "font");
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
    public void lockRing(int centreX, int centreY, LockTracker.Track track, long tick, AccessibilityConfig config) {
        LockIndicator.renderRing(graphics, centreX, centreY, track, tick, config);
    }
}
