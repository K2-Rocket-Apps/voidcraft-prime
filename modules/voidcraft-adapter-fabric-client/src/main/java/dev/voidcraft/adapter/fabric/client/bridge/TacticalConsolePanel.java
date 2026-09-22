package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockPanel;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Everything the Tactical console draws, as one call that needs no menu and no player.
 *
 * <p>Split out of {@link TacticalConsoleScreen} for the same reason {@link ConsoleChrome} was
 * split out of the two screens before it: a container screen cannot be constructed without an
 * inventory, and an inventory cannot be constructed without a player, so a screen's own drawing
 * code is unreachable from anything but a live game. Every decision behind this is already proved
 * without a client ({@link LockPanel}, {@code LockIndicatorLayout}, {@code LockPalette}); what is
 * left is placing them, and this is the form of that code a screenshot harness can actually call.
 * See {@code verification/issue-163-lock-ui/}.
 *
 * <p>Whoever calls it, the rows come from the one {@link LockTracker} the corner HUD reads and are
 * drawn by the one {@link LockIndicator} the corner HUD draws with.
 */
public final class TacticalConsolePanel {

    /** The panel's accent: violet, clear of Helm's cyan, Engineering's amber, and the alert ramp. */
    public static final int ACCENT = 0xFFB07CFF;

    /** The accent's lighter tint, for the heading. */
    public static final int HEADING_COLOR = 0xFFD7C0FF;

    /** Room for the indicator, its ring column, and the panel's own padding on both sides. */
    public static final int WIDTH = LockIndicator.WIDTH + 2 * ConsoleSpacing.PANEL_PADDING;

    /** The panel's height: enough for the heading, several lock rows, and the band line. */
    public static final int HEIGHT = 196;

    private static final int HEADING_Y = 8;
    private static final int FIRST_ROW_Y = HEADING_Y + 14;

    private TacticalConsolePanel() {
    }

    /**
     * Draws the whole panel.
     *
     * @param graphics the surface to draw on
     * @param font the panel's font
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param title the panel's heading
     * @param present whether this console is bound to a ship at all
     * @param shipAlertOrdinal the ship's alert level, for the border
     * @param locks this seat's published locks
     * @param clientTick the client tick the animation runs on
     * @param interference this seat's own suite's interference band, when it has one to report
     * @param config the viewer's accessibility settings
     */
    public static void render(
            GuiGraphics graphics,
            Font font,
            int left,
            int top,
            Component title,
            boolean present,
            int shipAlertOrdinal,
            LockTracker locks,
            long clientTick,
            Optional<InterferenceBand> interference,
            AccessibilityConfig config) {
        ConsoleChrome.panel(graphics, left, top, WIDTH, HEIGHT, ACCENT, present ? shipAlertOrdinal : 0);

        int textLeft = left + ConsoleSpacing.PANEL_PADDING;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, textLeft, top + HEADING_Y, HEADING_COLOR);

        if (!present) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), textLeft, top + FIRST_ROW_Y,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable(LockPanel.HEADING_KEY), textLeft, top + FIRST_ROW_Y);

        // The band keeps the bottom line so the lock rows above it never move when a jammer starts
        // or stops: it is a fact about the suite, not about any one lock.
        int bottom = top + HEIGHT - ConsoleSpacing.PANEL_PADDING;
        int rowsTop = top + FIRST_ROW_Y + ConsoleSpacing.ROW_HEIGHT;
        int available = bottom - (interference.isPresent() ? ConsoleSpacing.ROW_HEIGHT : 0) - rowsTop;

        drawLocks(graphics, font, textLeft, rowsTop, available, locks, clientTick, config);

        interference.ifPresent(band -> ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                interferenceLine(band), textLeft, bottom - ConsoleSpacing.ROW_HEIGHT));
    }

    /**
     * Draws as many lock rows as the panel has room for, in the order the server published them,
     * and reports any it could not fit rather than dropping them in silence.
     */
    private static void drawLocks(
            GuiGraphics graphics,
            Font font,
            int left,
            int top,
            int available,
            LockTracker locks,
            long clientTick,
            AccessibilityConfig config) {
        List<Readout> readouts = new ArrayList<>(locks.size());
        for (int index = 0; index < locks.size(); index++) {
            readouts.add(locks.track(index).readout());
        }
        LockPanel.Plan plan = LockPanel.plan(readouts, available);
        if (plan.noLocks()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable(LockPanel.EMPTY_KEY), left, top,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }
        int y = top;
        for (int index = 0; index < plan.shown(); index++) {
            y += LockIndicator.render(graphics, font, left, y, locks.track(index), clientTick, config);
        }
        if (plan.overflowed()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable(LockPanel.OVERFLOW_KEY, plan.hidden()), left, y);
        }
    }

    private static Component interferenceLine(InterferenceBand band) {
        return Component.translatable("voidcraft.ewar.interference",
                Component.translatable("voidcraft.ewar.band." + band.name().toLowerCase(Locale.ROOT)));
    }
}
