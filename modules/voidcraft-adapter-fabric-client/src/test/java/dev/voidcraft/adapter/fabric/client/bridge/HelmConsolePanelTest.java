package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.helm.HelmConsolePresentation;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Layout-level checks against a fake {@link HelmConsolePanel.Surface}: nothing is cut short,
 * nothing overlaps the panel's own bounds, and the "no signal" state draws only itself.
 */
class HelmConsolePanelTest {

    private static final AccessibilityConfig DEFAULT_ACCESSIBILITY =
            new AccessibilityConfig(false, false, false, 1.0, false, false);

    private static final int LEFT = 40;
    private static final int TOP = 60;

    @Test
    @DisplayName("an absent view draws only the panel, the heading, and the no-signal line")
    void absentViewDrawsOnlyNoSignal() {
        Recording surface = new Recording();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), HelmConsoleView.absent(),
                DEFAULT_ACCESSIBILITY);
        assertEquals(1, surface.panels.size());
        assertEquals(2, surface.texts.size(), "heading plus one no-signal line, nothing else");
        assertEquals(0, surface.rects.size(), "no bar is drawn with nothing to show");
    }

    @Test
    @DisplayName("a present view draws ten content rows plus the heading, and a two-part bar")
    void presentViewDrawsEveryRow() {
        Recording surface = new Recording();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), fullView(), DEFAULT_ACCESSIBILITY);
        assertEquals(1, surface.panels.size());
        // heading + ten content rows (the bar's own label is drawn as text too)
        assertEquals(11, surface.texts.size());
        assertEquals(2, surface.rects.size(), "the achieved-thrust bar draws a track and a fill");
    }

    @Test
    @DisplayName("every drawn rectangle and every text origin stays inside the panel's own bounds")
    void nothingEscapesThePanel() {
        Recording surface = new Recording();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), fullView(), DEFAULT_ACCESSIBILITY);
        int right = LEFT + HelmConsolePanel.PANEL_WIDTH;
        int bottom = TOP + HelmConsolePanel.PANEL_HEIGHT;
        for (int[] rect : surface.rects) {
            assertTrue(rect[0] >= LEFT && rect[0] + rect[2] <= right, "rect x out of bounds: " + rect[0]);
            assertTrue(rect[1] >= TOP && rect[1] + rect[3] <= bottom, "rect y out of bounds: " + rect[1]);
        }
        for (int[] origin : surface.textOrigins) {
            assertTrue(origin[0] >= LEFT && origin[0] < right, "text x out of bounds: " + origin[0]);
            assertTrue(origin[1] >= TOP && origin[1] < bottom, "text y out of bounds: " + origin[1]);
        }
    }

    @Test
    @DisplayName("the whole button grid, emergency stop included, sits inside the panel")
    void theButtonsFitThePanel() {
        int lastRowBottom = HelmConsolePanel.BUTTONS_TOP_OFFSET
                + (HelmConsolePanel.BUTTON_ROWS - 1) * HelmConsolePanel.BUTTON_ROW_PITCH
                + HelmConsolePanel.BUTTON_HEIGHT;
        assertTrue(lastRowBottom < HelmConsolePanel.PANEL_HEIGHT,
                "the emergency stop ends at " + lastRowBottom + " of " + HelmConsolePanel.PANEL_HEIGHT);
    }

    @Test
    @DisplayName("the achieved-thrust bar's fill never exceeds its own track width")
    void barFillNeverExceedsTrack() {
        Recording surface = new Recording();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), fullView(), DEFAULT_ACCESSIBILITY);
        int[] track = surface.rects.get(0);
        int[] fill = surface.rects.get(1);
        assertTrue(fill[2] <= track[2], "fill width " + fill[2] + " must not exceed track width " + track[2]);
    }

    private static HelmConsoleView fullView() {
        ActuatorExclusionSummary exclusions = new ActuatorExclusionSummary(1, 0, 0, 0, 2, 0);
        ControlLeaseProjection control = new ControlLeaseProjection(
                true, Optional.of(new StationRole("voidcraft", "helm")), Optional.of(ControlSharing.EXCLUSIVE),
                true, Optional.of("Pilot"), Optional.of(100L));
        return HelmConsolePresentation.viewOf(
                true, HelmStatus.SATURATED, true,
                0, 0, 12.0,
                Optional.of(new ShipAttitude(10, 2, -3)),
                Optional.empty(),
                500, 0, 0,
                600,
                exclusions,
                3, 3, 1,
                true, true, true,
                Optional.of(control),
                2);
    }

    /** Records every draw call so a test can assert on it without a client. */
    private static final class Recording implements HelmConsolePanel.Surface {
        private final List<int[]> panels = new ArrayList<>();
        private final List<Component> texts = new ArrayList<>();
        private final List<int[]> textOrigins = new ArrayList<>();
        private final List<int[]> rects = new ArrayList<>();

        @Override
        public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
            panels.add(new int[] {left, top, width, height});
        }

        @Override
        public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
            texts.add(text);
            textOrigins.add(new int[] {x, y});
        }

        @Override
        public void rect(int x, int y, int width, int height, int colorArgb) {
            rects.add(new int[] {x, y, width, height});
        }
    }
}
