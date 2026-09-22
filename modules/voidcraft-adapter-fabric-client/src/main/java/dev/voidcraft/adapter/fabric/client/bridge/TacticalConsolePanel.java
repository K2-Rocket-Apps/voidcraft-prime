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
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Everything the Tactical console draws, as one call that needs no menu, no player, and no
 * {@code GuiGraphics}.
 *
 * <p>Split out of {@link TacticalConsoleScreen} for the same reason {@link ConsoleChrome} was
 * split out of the two screens before it, and then split once more: a container screen cannot be
 * constructed without an inventory, an inventory cannot be constructed without a player, and a
 * {@code GuiGraphics} cannot be constructed outside a running client at all — so a screen's own
 * drawing code is unreachable from any test. What this class draws <i>onto</i> is therefore a
 * {@link Surface}: the real one is {@link TacticalConsoleSurface}, and a test's is a recorder.
 * That seam is what makes the claim that this console draws the seat's locks something a test
 * executes rather than something a reviewer reads.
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

    /** The key for the line a console with no ship shows. */
    public static final String NO_SIGNAL_KEY = "voidcraft.viewport.no_signal";

    /** The key for the suite's own interference line, which takes the band's word. */
    public static final String INTERFERENCE_KEY = "voidcraft.ewar.interference";

    static final int HEADING_Y = 8;
    static final int FIRST_ROW_Y = HEADING_Y + 14;

    private TacticalConsolePanel() {
    }

    /**
     * What the panel draws onto.
     *
     * <p>Three calls, because the panel makes three kinds of mark: its own chrome, a line of text,
     * and a lock row — which is the one thing it does not draw itself, because
     * {@link LockIndicator} does, and that is the point of the whole issue.
     */
    public interface Surface {

        /**
         * Draws the panel's background and its accent border.
         *
         * @param left the panel's left edge
         * @param top the panel's top edge
         * @param width the panel's width
         * @param height the panel's height
         * @param accentArgb the console's steady accent colour
         * @param shipAlertOrdinal the ship's alert level, which the border follows
         */
        void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal);

        /**
         * Draws one line of text.
         *
         * @param role what the line is for, which decides its shadow
         * @param text the line
         * @param x the left edge
         * @param y the top edge
         * @param colorArgb the colour
         */
        void text(ConsoleTypography role, Component text, int x, int y, int colorArgb);

        /**
         * Draws one lock row with the shared lock indicator.
         *
         * @param x the row's left edge
         * @param y the row's top edge
         * @param track the lock to draw
         * @param clientTick the client tick, for the pulse
         * @param config the viewer's accessibility settings
         * @return the height the row used
         */
        int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config);
    }

    /**
     * Draws the whole panel.
     *
     * @param surface what to draw onto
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
            Surface surface,
            int left,
            int top,
            Component title,
            boolean present,
            int shipAlertOrdinal,
            LockTracker locks,
            long clientTick,
            Optional<InterferenceBand> interference,
            AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(interference, "interference");
        surface.panel(left, top, WIDTH, HEIGHT, ACCENT, present ? shipAlertOrdinal : 0);

        int textLeft = left + ConsoleSpacing.PANEL_PADDING;
        surface.text(ConsoleTypography.HEADING, title, textLeft, top + HEADING_Y, HEADING_COLOR);

        if (!present) {
            surface.text(ConsoleTypography.VALUE, Component.translatable(NO_SIGNAL_KEY),
                    textLeft, top + FIRST_ROW_Y, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }

        surface.text(ConsoleTypography.LABEL, Component.translatable(LockPanel.HEADING_KEY),
                textLeft, top + FIRST_ROW_Y, ConsolePalette.textArgb(ConsoleTypography.LABEL));

        // The band keeps the bottom line so the lock rows above it never move when a jammer starts
        // or stops: it is a fact about the suite, not about any one lock.
        int bottom = top + HEIGHT - ConsoleSpacing.PANEL_PADDING;
        int rowsTop = top + FIRST_ROW_Y + ConsoleSpacing.ROW_HEIGHT;
        int available = bottom - (interference.isPresent() ? ConsoleSpacing.ROW_HEIGHT : 0) - rowsTop;

        drawLocks(surface, textLeft, rowsTop, available, locks, clientTick, config);

        interference.ifPresent(band -> surface.text(ConsoleTypography.LABEL, interferenceLine(band),
                textLeft, bottom - ConsoleSpacing.ROW_HEIGHT, ConsolePalette.textArgb(ConsoleTypography.LABEL)));
    }

    /**
     * Draws as many lock rows as the panel has room for, in the order the server published them,
     * and reports any it could not fit rather than dropping them in silence.
     *
     * <p>Every line here is drawn only when {@link LockPanel} said there was room for it. A plan
     * that fits nothing at all — a panel shorter than one line, which the shipped size never is —
     * draws nothing, rather than writing its overflow count across the panel's own border.
     */
    private static void drawLocks(
            Surface surface,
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
            if (available >= LockPanel.OVERFLOW_HEIGHT) {
                surface.text(ConsoleTypography.VALUE, Component.translatable(LockPanel.EMPTY_KEY),
                        left, top, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            }
            return;
        }
        int y = top;
        for (int index = 0; index < plan.shown(); index++) {
            y += surface.lockRow(left, y, locks.track(index), clientTick, config);
        }
        if (plan.overflowed() && plan.usedHeight() >= LockPanel.OVERFLOW_HEIGHT) {
            surface.text(ConsoleTypography.LABEL, Component.translatable(LockPanel.OVERFLOW_KEY, plan.hidden()),
                    left, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        }
    }

    private static Component interferenceLine(InterferenceBand band) {
        return Component.translatable(INTERFERENCE_KEY, Component.translatable(keyOf("voidcraft.ewar.band", band)));
    }

    /**
     * One translation key per band, so interference reads as a word rather than a shouted
     * identifier — the same {@code keyOf} shape {@code ScienceHud} uses for the same enum.
     */
    private static String keyOf(String prefix, InterferenceBand band) {
        return prefix + "." + band.name().toLowerCase(Locale.ROOT);
    }
}
