package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Everything the Helm console draws, as one call that needs no menu, no player, and no client —
 * only a {@link HelmConsoleView} and a {@link Surface} to draw it on. Issue #166's redesign: ten
 * fixed content rows above the unchanged maneuver grid, none of which move regardless of what data
 * arrives, the same fixed-box-nothing-moves rule Issue #162's Tactical console follows.
 */
public final class HelmConsolePanel {

    /** The panel's own footprint, unchanged in width, taller for the ten content rows. */
    public static final int PANEL_WIDTH = 216;

    /** Where the unchanged maneuver button grid starts, lower than before. */
    public static final int BUTTONS_TOP_OFFSET = 144;

    /** One button's height, and the step from one button row to the next. */
    public static final int BUTTON_HEIGHT = 20;
    public static final int BUTTON_ROW_PITCH = 22;

    /** Three rows of maneuvers, a row of pitch and roll, then the emergency stop across the whole width. */
    public static final int BUTTON_ROWS = 5;

    /**
     * Tall enough for the whole button grid, emergency stop included, and a margin under it. It was a
     * fixed 222, which left the emergency stop hanging eight pixels past the panel's bottom edge.
     */
    public static final int PANEL_HEIGHT = BUTTONS_TOP_OFFSET + (BUTTON_ROWS - 1) * BUTTON_ROW_PITCH + BUTTON_HEIGHT
            + ConsoleSpacing.COMPACT_PADDING;

    private static final int HEADING_Y_OFFSET = 8;
    private static final int CONTENT_TOP_OFFSET = 30;
    private static final int ROW_HEIGHT = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    private static final int BAR_ROW_HEIGHT = 16;

    private HelmConsolePanel() {
    }

    /**
     * Draws the whole console: panel chrome, heading, and ten content rows.
     *
     * @param surface where to draw
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param heading the console's own title, already localized
     * @param view what to show
     * @param config the viewer's accessibility settings
     */
    public static void render(
            Surface surface, int left, int top, Component heading, HelmConsoleView view, AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(heading, "heading");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(config, "config");
        surface.panel(left, top, PANEL_WIDTH, PANEL_HEIGHT, ConsoleAccent.HELM.borderArgb(), view.shipAlertOrdinal());
        int textLeft = left + ConsoleSpacing.COMPACT_PADDING;
        surface.text(ConsoleTypography.HEADING, heading, textLeft, top + HEADING_Y_OFFSET,
                ConsoleAccent.HELM.headingArgb());

        if (!view.present()) {
            surface.text(ConsoleTypography.VALUE, Component.translatable("voidcraft.viewport.no_signal"),
                    textLeft, top + CONTENT_TOP_OFFSET, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }

        int y = top + CONTENT_TOP_OFFSET;
        drawControl(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawStatus(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawSpeed(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawAttitude(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawThrustCommanded(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawThrustAchievedBar(surface, textLeft, y, view, config);
        y += BAR_ROW_HEIGHT;
        drawAssists(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawExclusions(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawDegraded(surface, textLeft, y, view, config);
        y += ROW_HEIGHT;
        drawShipCondition(surface, textLeft, y, view, config);
    }

    private static void drawControl(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component control = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.token"), controlValue(view.control(), view.tokenHeld()));
        surface.text(ConsoleTypography.VALUE, control, x, y, ConsolePalette.textArgb(ConsoleTypography.VALUE));
    }

    private static void drawStatus(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component statusValue = view.allocatorFaultText().isPresent()
                ? Component.translatable("voidcraft.helm.status_with_reason",
                        componentOf(view.statusText()), componentOf(view.allocatorFaultText().get()))
                : componentOf(view.statusText());
        Component status = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.status"), statusValue);
        surface.text(ConsoleTypography.VALUE, status, x, y, ConsolePalette.stateArgb(view.statusState(), config));
    }

    private static Component controlValue(Optional<ControlLeaseProjection> control, boolean tokenHeld) {
        if (control.isEmpty() || !control.get().present()) {
            return Component.translatable(tokenHeld ? "voidcraft.helm.token.held" : "voidcraft.helm.token.free");
        }
        ControlLeaseProjection lease = control.get();
        if (!lease.held()) {
            return Component.translatable("voidcraft.helm.token.free");
        }
        return lease.holderName()
                .map(name -> Component.translatable("voidcraft.helm.control.held_by", name))
                .orElseGet(() -> Component.translatable("voidcraft.helm.token.held"));
    }

    private static void drawSpeed(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value = Component.translatable("voidcraft.helm.speed_line",
                oneDecimal(view.speedMetresPerSecond()), componentOf(view.speedDirection()));
        Component line = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.helm.speed"), value);
        surface.text(ConsoleTypography.VALUE, line, x, y, ConsolePalette.textArgb(ConsoleTypography.VALUE));
    }

    private static void drawAttitude(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value = view.attitude().map(HelmConsolePanel::attitudeLine)
                .orElseGet(() -> Component.translatable("voidcraft.helm.attitude.unavailable"));
        Component line = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.helm.attitude"), value);
        int color = view.attitude().isPresent()
                ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                : ConsolePalette.stateArgb(ConsoleState.STALE, config);
        surface.text(ConsoleTypography.LABEL, line, x, y, color);
    }

    private static Component attitudeLine(ShipAttitude attitude) {
        return Component.translatable("voidcraft.helm.attitude_line",
                Math.round(attitude.headingDegrees()), Math.round(attitude.pitchDegrees()),
                Math.round(attitude.rollDegrees()));
    }

    private static void drawThrustCommanded(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value = Component.translatable("voidcraft.helm.thrust_line",
                Math.round(view.thrustRequestedNewtons()), componentOf(view.thrustDirection()));
        Component line = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.helm.thrust"), value);
        surface.text(ConsoleTypography.LABEL, line, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
    }

    private static void drawThrustAchievedBar(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        int fillPermille = view.thrustAchievedPermille();
        ConsoleState state = ConsoleBar.stateFor(1000 - fillPermille, 150, 400);
        Component label = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.thrust_achieved"),
                Component.translatable("voidcraft.console.permille_percent", fillPermille / 10));
        if (config.colorSafePalette() && state != ConsoleState.NORMAL) {
            label = label.copy().append(" ").append(Component.translatable(ConsolePalette.cueKey(state)));
        }
        surface.text(ConsoleTypography.LABEL, label, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        int barWidth = PANEL_WIDTH - 2 * ConsoleSpacing.COMPACT_PADDING;
        int barY = y + ConsoleSpacing.GUTTER + 6;
        surface.rect(x, barY, barWidth, ConsoleSpacing.BAR_HEIGHT, ConsolePalette.BAR_TRACK);
        int filled = ConsoleBar.filledWidth(barWidth, fillPermille);
        surface.rect(x, barY, filled, ConsoleSpacing.BAR_HEIGHT, ConsolePalette.stateArgb(state, config));
    }

    private static void drawAssists(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        boolean any = view.dampingArmed() || view.headingHoldArmed() || view.velocityMatchArmed() || view.hoverArmed();
        Component value = any
                ? assistsValue(view)
                : Component.translatable("voidcraft.helm.assists.none");
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.assists"), value);
        surface.text(ConsoleTypography.LABEL, line, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
    }

    private static Component assistsValue(HelmConsoleView view) {
        Component value = view.hoverArmed() ? Component.translatable("voidcraft.helm.assists.hover") : null;
        if (view.dampingArmed()) {
            Component one = Component.translatable("voidcraft.helm.assists.damping");
            value = value == null ? one : value.copy().append(" ").append(one);
        }
        if (view.headingHoldArmed()) {
            Component one = Component.translatable("voidcraft.helm.assists.heading_hold");
            value = value == null ? one : value.copy().append(" ").append(one);
        }
        if (view.velocityMatchArmed()) {
            Component one = Component.translatable("voidcraft.helm.assists.velocity_match");
            value = value == null ? one : value.copy().append(" ").append(one);
        }
        return value;
    }

    private static void drawExclusions(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value;
        int color;
        if (view.exclusions().isEmpty()) {
            value = Component.translatable("voidcraft.helm.exclusion.none");
            color = ConsolePalette.textArgb(ConsoleTypography.LABEL);
        } else {
            value = null;
            for (HelmConsoleView.ExclusionRow row : view.exclusions()) {
                Component one = Component.translatable("voidcraft.helm.exclusion_row",
                        row.count(), componentOf(row.label()));
                value = value == null ? one : value.copy().append(", ").append(one);
            }
            color = ConsolePalette.stateArgb(ConsoleState.WARNING, config);
        }
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.excluded"), value);
        surface.text(ConsoleTypography.LABEL, line, x, y, color);
    }

    private static void drawDegraded(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.degraded"), view.degradedCount());
        int color = view.degradedCount() > 0
                ? ConsolePalette.stateArgb(ConsoleState.WARNING, config)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        surface.text(ConsoleTypography.LABEL, line, x, y, color);
    }

    private static void drawShipCondition(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.bridge.ship_condition"), componentOf(view.shipConditionText()));
        surface.text(ConsoleTypography.LABEL, line, x, y, AlertPalette.levelArgb(view.shipAlertOrdinal(), config));
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * A {@link ConsoleText} as a real {@code Component}, resolving nested arguments in turn.
     *
     * @param text the text
     * @return the component
     */
    static Component componentOf(ConsoleText text) {
        Object[] args = text.args().stream()
                .map(arg -> arg instanceof ConsoleText nested ? componentOf(nested) : arg)
                .toArray();
        return Component.translatable(text.key(), args);
    }

    /** What {@link #render} draws onto: a real {@code GuiGraphics}, or a fake for tests. */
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
         * Draws one filled rectangle: the one primitive a bar's track and fill are both built from.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the width
         * @param height the height
         * @param colorArgb the colour
         */
        void rect(int x, int y, int width, int height, int colorArgb);
    }
}
