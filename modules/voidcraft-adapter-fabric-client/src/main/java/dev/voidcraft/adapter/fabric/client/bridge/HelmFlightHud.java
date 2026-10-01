package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.HelmNavView;
import dev.voidcraft.client.helm.NavPlot;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.model.power.PowerDistribution;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * What the Helm's flight view draws over the world (task #34, ADR-0099): a strip of flight readings and the keys at
 * the top right, and a heading-up navigation plot at the bottom right.
 *
 * <p>Every reading is the Helm panel's own, off the same {@link HelmConsoleView}: the view is the panel's readings
 * moved out of the way, not a second set of them.
 *
 * <p>The top left belongs to the combat HUD's contact plot, which the game draws under any screen, so the contacts
 * this seat can see stay on screen; the caller says how much of it the HUD takes ({@link Layout#of}). The bottom
 * centre belongs to the hotbar. On a screen too narrow for the strip beside the HUD, the strip goes under it and the
 * plot shrinks to fit below.
 */
public final class HelmFlightHud {

    static final int EDGE = 4;
    static final int ROW = 11;
    /** Readings, then two lines of keys. */
    static final int STRIP_ROWS = 6;
    static final int STRIP_PAD = 5;
    static final int STRIP_HEIGHT = 2 * STRIP_PAD + STRIP_ROWS * ROW;
    static final int MAX_STRIP_WIDTH = 380;
    /** The narrowest the strip is drawn beside the HUD; narrower, and it goes under it. */
    static final int MIN_STRIP_WIDTH = 220;
    static final int MAX_PLOT_RADIUS = 52;
    static final int MIN_PLOT_RADIUS = 24;
    static final int PLOT_PAD = 8;
    /** The plot's two lines under its disc. */
    static final int PLOT_TEXT = 2 * ROW + 2;
    /** The hotbar's half width and, with the status bars over it, its height: the bottom centre is the game's. */
    static final int HOTBAR_HALF_WIDTH = 91;
    static final int HOTBAR_HEIGHT = 39;
    /** Dots round each ring. */
    private static final int RING_DOTS = 48;

    private HelmFlightHud() {
    }

    /**
     * Draws the flight view's overlay.
     *
     * @param surface where to draw
     * @param layout where everything goes on this screen
     * @param view the Helm panel's readings
     * @param power the Helm's power distribution
     * @param course where she is and where she is going, empty when her position is not known here
     * @param keys the two key lines, already worded
     * @param config the accessibility switches
     */
    public static void render(HelmConsolePanel.Surface surface, Layout layout, HelmConsoleView view,
            PowerDistribution power, Optional<Course> course, List<Component> keys, AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(course, "course");
        Slot strip = layout.strip();
        surface.panel(strip.x(), strip.y(), strip.width(), strip.height(), ConsoleAccent.HELM.borderArgb(),
                view.shipAlertOrdinal());
        int inner = strip.width() - 2 * STRIP_PAD;
        int column = (inner - STRIP_PAD) / 2;
        int left = strip.x() + STRIP_PAD;
        int right = left + column + STRIP_PAD;
        int y = strip.y() + STRIP_PAD;
        if (!view.present()) {
            text(surface, ConsoleTypography.VALUE, Component.translatable("voidcraft.viewport.no_signal"), left, y,
                    inner, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
        } else {
            HelmNavView nav = view.nav();
            int value = ConsolePalette.textArgb(ConsoleTypography.VALUE);
            text(surface, ConsoleTypography.VALUE, labelled("voidcraft.helm.speed",
                    Component.translatable("voidcraft.helm.speed_line",
                            String.format(Locale.ROOT, "%.1f", view.speedMetresPerSecond()),
                            HelmConsolePanel.componentOf(view.speedDirection()))), left, y, column, value);
            text(surface, ConsoleTypography.VALUE, view.attitude().map(HelmFlightHud::attitude)
                    .orElseGet(() -> Component.translatable("voidcraft.helm.attitude.unavailable")), right, y,
                    column, value);
            y += ROW;
            text(surface, ConsoleTypography.VALUE, HelmConsolePanel.componentOf(nav.altitudeText()), left, y, column,
                    value);
            text(surface, ConsoleTypography.VALUE, Component.translatable("voidcraft.helm.flight_view.lever",
                    HelmConsolePanel.componentOf(nav.throttleText()), power.toString()), right, y, column, value);
            y += ROW;
            text(surface, ConsoleTypography.VALUE, labelled("voidcraft.helm.flight_view.autopilot",
                    HelmConsolePanel.componentOf(nav.autopilotText())), left, y, column,
                    ConsolePalette.stateArgb(nav.autopilotState(), config));
            text(surface, ConsoleTypography.LABEL, HelmConsolePanel.componentOf(nav.routeText()), right, y, column,
                    ConsolePalette.textArgb(ConsoleTypography.LABEL));
            y += ROW;
            text(surface, ConsoleTypography.VALUE, labelled("voidcraft.helm.target",
                    HelmConsolePanel.componentOf(nav.targetText())), left, y, column,
                    ConsolePalette.stateArgb(nav.targetState(), config));
            text(surface, ConsoleTypography.VALUE, labelled("voidcraft.helm.status",
                    HelmConsolePanel.componentOf(view.statusText())), right, y, column,
                    ConsolePalette.stateArgb(view.statusState(), config));
        }
        y = strip.y() + STRIP_PAD + 4 * ROW;
        for (Component line : keys.subList(0, Math.min(2, keys.size()))) {
            text(surface, ConsoleTypography.LABEL, line, left, y, inner,
                    ConsolePalette.textArgb(ConsoleTypography.LABEL));
            y += ROW;
        }
        drawPlot(surface, layout, view, course, config);
    }

    /** The plot: rings, her, and where the autopilot is flying her, with its distance. */
    private static void drawPlot(HelmConsolePanel.Surface surface, Layout layout, HelmConsoleView view,
            Optional<Course> course, AccessibilityConfig config) {
        Slot panel = layout.plot();
        int radius = layout.plotRadius();
        surface.panel(panel.x(), panel.y(), panel.width(), panel.height(), ConsoleAccent.HELM.borderArgb(),
                view.shipAlertOrdinal());
        int cx = panel.x() + PLOT_PAD + radius;
        int cy = panel.y() + PLOT_PAD + radius;
        int ring = ConsolePalette.textArgb(ConsoleTypography.LABEL) & 0x7FFFFFFF;
        for (double share : new double[] {0.5, 1.0}) {
            for (int dot = 0; dot < RING_DOTS; dot++) {
                double angle = 2 * Math.PI * dot / RING_DOTS;
                surface.rect(cx + (int) Math.round(Math.sin(angle) * radius * share),
                        cy - (int) Math.round(Math.cos(angle) * radius * share), 1, 1, ring);
            }
        }
        // Her, pointing ahead, which is up: a three-row arrowhead.
        int own = ConsolePalette.stateArgb(ConsoleState.SELECTED, config);
        surface.rect(cx, cy - 3, 1, 1, own);
        surface.rect(cx - 1, cy - 2, 3, 2, own);
        surface.rect(cx - 2, cy, 5, 2, own);
        int textX = panel.x() + PLOT_PAD;
        int textY = panel.y() + 2 * (PLOT_PAD + radius) - 2;
        int textWidth = panel.width() - 2 * PLOT_PAD;
        int label = ConsolePalette.textArgb(ConsoleTypography.LABEL);
        if (course.isEmpty()) {
            text(surface, ConsoleTypography.LABEL, Component.translatable("voidcraft.helm.flight_view.no_position"),
                    textX, textY, textWidth, ConsolePalette.stateArgb(ConsoleState.STALE, config));
            return;
        }
        Course here = course.get();
        Optional<NavPlot.Mark> mark = here.destination().map(point -> NavPlot.place(here.x(), here.z(),
                here.headingDegrees(), point.x(), point.z(), here.scaleMetres()));
        if (mark.isPresent()) {
            NavPlot.Mark destination = mark.get();
            int dx = (int) Math.round(destination.x() * radius);
            int dy = (int) Math.round(destination.y() * radius);
            int route = ConsolePalette.stateArgb(view.nav().autopilotState(), config);
            int steps = Math.max(1, (int) Math.round(Math.hypot(dx, dy) / 3));
            for (int step = 1; step < steps; step++) {
                surface.rect(cx + dx * step / steps, cy + dy * step / steps, 1, 1, route);
            }
            surface.rect(cx + dx - 2, cy + dy - 2, 5, 5, route);
            if (!destination.beyond()) {
                // A hollow square: there. A filled one on the ring: farther than the plot shows.
                surface.rect(cx + dx - 1, cy + dy - 1, 3, 3, ConsolePalette.BAR_TRACK);
            }
        }
        text(surface, ConsoleTypography.LABEL, Component.translatable("voidcraft.helm.flight_view.scale",
                distance(here.scaleMetres())), textX, textY, textWidth, label);
        Component second = mark.map(destination -> (Component) Component.translatable(
                destination.beyond() ? "voidcraft.helm.flight_view.destination_beyond"
                        : "voidcraft.helm.flight_view.destination", distance(destination.distanceMetres())))
                .orElseGet(() -> Component.translatable("voidcraft.helm.flight_view.no_destination"));
        text(surface, ConsoleTypography.LABEL, second, textX, textY + ROW, textWidth, label);
    }

    private static Component attitude(ShipAttitude attitude) {
        return Component.translatable("voidcraft.helm.attitude_line", Math.round(attitude.headingDegrees()),
                Math.round(attitude.pitchDegrees()), Math.round(attitude.rollDegrees()));
    }

    private static Component labelled(String labelKey, Component value) {
        return Component.translatable("voidcraft.console.label_value_plain", Component.translatable(labelKey), value);
    }

    private static String distance(double metres) {
        return metres >= 1_000 ? String.format(Locale.ROOT, "%.2f km", metres / 1_000.0)
                : String.format(Locale.ROOT, "%d m", Math.round(metres));
    }

    private static void text(HelmConsolePanel.Surface surface, ConsoleTypography role, Component text, int x, int y,
            int width, int color) {
        surface.text(role, surface.clip(text, width), x, y, color);
    }

    /**
     * Where the overlay goes on one screen.
     *
     * @param strip the readings and keys
     * @param plot the navigation plot's panel
     * @param plotRadius the plot's disc radius
     */
    public record Layout(Slot strip, Slot plot, int plotRadius) {

        /**
         * The layout for a screen whose top left the combat HUD takes a box of.
         *
         * @param screenWidth the screen's width, GUI pixels
         * @param screenHeight the screen's height, GUI pixels
         * @param hudWidth the combat HUD's width from the left edge, GUI pixels; zero when it is off
         * @param hudHeight its height from the top edge
         * @return the layout
         */
        public static Layout of(int screenWidth, int screenHeight, int hudWidth, int hudHeight) {
            int beside = screenWidth - 2 * EDGE - Math.max(0, hudWidth) - EDGE;
            int under = Math.max(0, hudHeight) + EDGE;
            Slot strip;
            if (beside >= MIN_STRIP_WIDTH || hudWidth <= 0
                    || under + STRIP_HEIGHT + 2 * (MIN_PLOT_RADIUS + PLOT_PAD) + PLOT_TEXT + 2 * EDGE
                            > screenHeight - HOTBAR_HEIGHT) {
                // Beside the HUD: on a screen with no room under it either, narrow, its lines cut short.
                int width = Math.min(MAX_STRIP_WIDTH, Math.max(0, beside));
                strip = new Slot(screenWidth - EDGE - width, EDGE, width, STRIP_HEIGHT);
            } else {
                int width = Math.min(MAX_STRIP_WIDTH, screenWidth - 2 * EDGE);
                strip = new Slot(screenWidth - EDGE - width, under, width, STRIP_HEIGHT);
            }
            // On a narrow screen the plot's corner reaches over the hotbar: it then stands on the hotbar instead.
            int widest = 2 * (MAX_PLOT_RADIUS + PLOT_PAD);
            boolean overHotbar = screenWidth - EDGE - widest < screenWidth / 2 + HOTBAR_HALF_WIDTH + EDGE;
            int bottom = overHotbar ? screenHeight - HOTBAR_HEIGHT - EDGE : screenHeight - EDGE;
            int room = bottom - strip.bottom() - EDGE - PLOT_TEXT;
            int radius = Math.max(MIN_PLOT_RADIUS, Math.min(MAX_PLOT_RADIUS, room / 2 - PLOT_PAD));
            int width = 2 * (radius + PLOT_PAD);
            int height = width + PLOT_TEXT;
            Slot plot = new Slot(screenWidth - EDGE - width, bottom - height, width, height);
            return new Layout(strip, plot, radius);
        }
    }

    /**
     * Where she is and where she is going, as this client knows it.
     *
     * @param x her position, world x
     * @param z her position, world z
     * @param headingDegrees her heading
     * @param destination where the autopilot is flying her, empty when it is flying her nowhere in particular
     * @param scaleMetres the plot's outer ring
     */
    public record Course(double x, double z, double headingDegrees, Optional<Point> destination, double scaleMetres) {

        public Course {
            Objects.requireNonNull(destination, "destination");
        }

        /**
         * Her course, with the plot scaled to hold its destination.
         *
         * @param x her position, world x
         * @param z her position, world z
         * @param headingDegrees her heading
         * @param destination where the autopilot is flying her
         * @return the course
         */
        public static Course of(double x, double z, double headingDegrees, Optional<Point> destination) {
            double farthest = destination.map(point -> Math.hypot(point.x() - x, point.z() - z)).orElse(0.0);
            return new Course(x, z, headingDegrees, destination, NavPlot.scaleFor(farthest));
        }
    }

    /**
     * A world point, horizontally.
     *
     * @param x world x
     * @param z world z
     */
    public record Point(double x, double z) {
    }

    /**
     * A rectangle on the screen.
     *
     * @param x its left edge
     * @param y its top edge
     * @param width its width
     * @param height its height
     */
    public record Slot(int x, int y, int width, int height) {

        int right() {
            return x + width;
        }

        int bottom() {
            return y + height;
        }

        boolean overlaps(Slot other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }
    }
}
