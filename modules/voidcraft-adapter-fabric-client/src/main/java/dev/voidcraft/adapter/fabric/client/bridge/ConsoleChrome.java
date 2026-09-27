package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Issue #148's one console visual language: the drawing half. {@code EngineeringConsoleScreen}
 * and {@code HelmConsoleScreen} each drew their own panel border and their own bar before this
 * existed; this is the thin Fabric-side helper every bridge station panel calls instead, so the
 * pure decisions in {@code dev.voidcraft.client.bridge} (which colour, which fill width, which
 * cue) reach a real {@link GuiGraphics} exactly once.
 *
 * <p>Nothing here decides a colour or a fill width itself — {@link ConsolePalette} and {@link
 * ConsoleBar} do, so those decisions stay unit-testable without a client. This class only calls
 * the engine with the numbers they hand back, which is the one part nothing can test without a
 * screen.
 */
public final class ConsoleChrome {

    private ConsoleChrome() {
    }

    /**
     * Draws a console panel's dark background and its accent border, pulsing at critical ship
     * alert unless the viewer has reduced flash — the same {@link BridgeAccessibleEffects} rule
     * every bridge station already honoured before this helper existed.
     *
     * @param graphics the surface to draw on
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param width the panel's width
     * @param height the panel's height
     * @param accentColor this console's own steady accent colour
     * @param shipAlertOrdinal the ship's current {@code AlertLevel} ordinal, or {@code 0} when the
     *     console has no ship to read one from
     */
    public static void panel(
            GuiGraphics graphics, int left, int top, int width, int height, int accentColor, int shipAlertOrdinal) {
        int border = BridgeAccessibleEffects.borderColor(shipAlertOrdinal, accentColor);
        int t = ConsoleSpacing.BORDER_THICKNESS;
        graphics.fill(left, top, left + width, top + height, ConsolePalette.BACKGROUND);
        graphics.fill(left, top, left + width, top + t, border);
        graphics.fill(left, top + height - t, left + width, top + height, border);
        graphics.fill(left, top, left + t, top + height, border);
        graphics.fill(left + width - t, top, left + width, top + height, border);
    }

    /**
     * Draws one line of text in a typography role's colour.
     *
     * @param graphics the surface to draw on
     * @param font the panel's font
     * @param role which role this text plays on the panel
     * @param text the text
     * @param x the left edge
     * @param y the top edge
     */
    public static void text(GuiGraphics graphics, Font font, ConsoleTypography role, Component text, int x, int y) {
        text(graphics, font, role, text, x, y, ConsolePalette.textArgb(role));
    }

    /**
     * Draws one line of text in a typography role's shadow style, with an explicit colour — for
     * {@link ConsoleTypography#HEADING}, whose colour is a console's own accent hue rather than a
     * fixed one.
     *
     * @param graphics the surface to draw on
     * @param font the panel's font
     * @param role which role this text plays on the panel, for its shadow style
     * @param text the text
     * @param x the left edge
     * @param y the top edge
     * @param colorArgb the colour to draw with
     */
    public static void text(
            GuiGraphics graphics, Font font, ConsoleTypography role, Component text, int x, int y, int colorArgb) {
        Objects.requireNonNull(role, "role");
        graphics.drawString(font, text, x, y, colorArgb, role.emphasized());
    }

    /**
     * Fits one line to a width with the panel's own font: unchanged when it fits, otherwise cut and
     * ended with an ellipsis. Every console line that carries server-sent text is drawn through this or
     * an equivalent, so a long line is cut at the panel's edge rather than drawn past it.
     *
     * @param font the panel's font
     * @param text the line
     * @param maxWidth the width it may take, in GUI pixels
     * @return the line, fitted
     */
    public static Component fit(Font font, Component text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = String.valueOf('\u2026');
        String cut = font.plainSubstrByWidth(text.getString(), Math.max(0, maxWidth - font.width(ellipsis)));
        return Component.literal(cut + ellipsis);
    }

    /**
     * Draws one labelled bar: the label above, the track and its fill below, banded into a {@link
     * ConsoleState} by {@link ConsoleBar#stateFor}. A colour-safe viewer additionally reads the
     * band's non-colour cue beside the label whenever the bar is not reading {@link
     * ConsoleState#NORMAL}, so a bar with no accompanying word never leaves a colour-safe viewer
     * reading colour alone.
     *
     * @param graphics the surface to draw on
     * @param font the panel's font
     * @param x the left edge
     * @param y the label's top edge
     * @param width the bar's full width
     * @param fillPermille how full the bar is, in thousandths
     * @param warningPermille the fill level at and above which the bar reads as {@link
     *     ConsoleState#WARNING}
     * @param criticalPermille the fill level at and above which the bar reads as {@link
     *     ConsoleState#CRITICAL}
     * @param label the bar's caption
     * @param config the viewer's accessibility settings
     */
    public static void bar(
            GuiGraphics graphics,
            Font font,
            int x,
            int y,
            int width,
            int fillPermille,
            int warningPermille,
            int criticalPermille,
            Component label,
            AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        ConsoleState state = ConsoleBar.stateFor(fillPermille, warningPermille, criticalPermille);
        Component caption = state == ConsoleState.NORMAL || !config.colorSafePalette()
                ? label
                : label.copy().append(" ").append(Component.translatable(ConsolePalette.cueKey(state)));
        text(graphics, font, ConsoleTypography.LABEL, caption, x, y);
        int barY = y + ConsoleSpacing.GUTTER + 6;
        int barHeight = ConsoleSpacing.BAR_HEIGHT;
        graphics.fill(x, barY, x + width, barY + barHeight, ConsolePalette.BAR_TRACK);
        int filled = ConsoleBar.filledWidth(width, fillPermille);
        graphics.fill(x, barY, x + filled, barY + barHeight, ConsolePalette.stateArgb(state, config));
    }

    /**
     * Draws one labelled quantity gauge: a fixed information colour, not banded by severity,
     * for a reading like a coolant reserve where running low is a quantity, not a warning.
     *
     * @param graphics the surface to draw on
     * @param font the panel's font
     * @param x the left edge
     * @param y the label's top edge
     * @param width the bar's full width
     * @param fillPermille how full the bar is, in thousandths
     * @param label the bar's caption
     */
    public static void bar(
            GuiGraphics graphics, Font font, int x, int y, int width, int fillPermille, Component label) {
        text(graphics, font, ConsoleTypography.LABEL, label, x, y);
        int barY = y + ConsoleSpacing.GUTTER + 6;
        int barHeight = ConsoleSpacing.BAR_HEIGHT;
        graphics.fill(x, barY, x + width, barY + barHeight, ConsolePalette.BAR_TRACK);
        int filled = ConsoleBar.filledWidth(width, fillPermille);
        graphics.fill(x, barY, x + filled, barY + barHeight, ConsolePalette.INFO_FILL);
    }
}
