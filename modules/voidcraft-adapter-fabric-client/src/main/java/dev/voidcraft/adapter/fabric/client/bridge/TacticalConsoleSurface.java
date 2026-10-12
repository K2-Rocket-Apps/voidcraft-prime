package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockTracker;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Tactical console panel's real surface: the marks it makes, made on a live
 * {@link GuiGraphics}.
 *
 * <p>Everything here is one call through to code that already existed —
 * {@link ConsoleChrome#panel}, {@link ConsoleChrome#text}, {@link LockIndicator#render} — and
 * nothing here decides anything. That is deliberate: this is the part of the console no test can
 * reach, so it is kept small enough to read, and every decision it would otherwise have made
 * lives in {@link TacticalConsolePanel} where a test does reach it.
 *
 * @param graphics the surface to draw on
 * @param font the panel's font
 */
public record TacticalConsoleSurface(GuiGraphics graphics, Font font) implements TacticalConsolePanel.Surface {

    /** @throws NullPointerException if either argument is null */
    public TacticalConsoleSurface {
        Objects.requireNonNull(graphics, "graphics");
        Objects.requireNonNull(font, "font");
    }

    @Override
    public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
        ConsoleChrome.panel(graphics, left, top, width, height, accentArgb, shipAlertOrdinal);
    }

    @Override
    public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
        ConsoleChrome.text(graphics, font, role, text, x, y, colorArgb);
    }

    @Override
    public void section(int x, int y, int width, int height, int accentArgb) {
        HoloChrome.band(graphics, x, y, width, height, accentArgb);
        HoloChrome.rule(graphics, x, y + ConsoleSpacing.HEADING_ROW_HEIGHT - 1, width, accentArgb);
    }

    @Override
    public int width(Component text) {
        return font.width(text);
    }

    @Override
    public Component clip(Component text, int maxWidth) {
        return ConsoleChrome.fit(font, text, maxWidth);
    }

    @Override
    public int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config) {
        return LockIndicator.render(graphics, font, x, y, track, clientTick, config);
    }
}
