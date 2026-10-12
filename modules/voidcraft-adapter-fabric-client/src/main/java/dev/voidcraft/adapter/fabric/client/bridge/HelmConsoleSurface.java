package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.ConsoleTypography;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Helm console panel's real surface: the marks it makes, made on a live {@link GuiGraphics}.
 *
 * <p>Everything here is one call through to code that already existed — {@link ConsoleChrome#panel},
 * {@link ConsoleChrome#text}, {@link GuiGraphics#fill} — and nothing here decides anything. Every
 * decision {@link HelmConsolePanel} would otherwise have to make here instead lives there, where a
 * test can reach it without a client.
 *
 * @param graphics the surface to draw on
 * @param font the panel's font
 */
public record HelmConsoleSurface(GuiGraphics graphics, Font font) implements HelmConsolePanel.Surface {

    /** @throws NullPointerException if either argument is null */
    public HelmConsoleSurface {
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
    public void rect(int x, int y, int width, int height, int colorArgb) {
        graphics.fill(x, y, x + width, y + height, colorArgb);
    }

    @Override
    public void bar(int x, int y, int width, int height, int filledWidth, int fillArgb) {
        HoloChrome.bar(graphics, x, y, width, height, filledWidth, fillArgb);
    }

    @Override
    public void pip(int x, int y, int width, int height, boolean lit, int litArgb) {
        HoloChrome.pip(graphics, x, y, width, height, lit, litArgb);
    }

    @Override
    public int width(Component text) {
        return font.width(text);
    }

    @Override
    public Component clip(Component text, int maxWidth) {
        return ConsoleChrome.fit(font, text, maxWidth);
    }
}
