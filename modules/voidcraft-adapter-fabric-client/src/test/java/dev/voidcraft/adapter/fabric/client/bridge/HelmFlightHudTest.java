package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.model.power.PowerDistribution;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task #34 (ADR-0099): the Helm flight view's overlay, measured in Minecraft's own font on the screens players have:
 * 1080p at GUI scales 2, 3 and 4 (960×540, 640×360, 480×270) and 720p at its default 3 (426×240). Nothing may
 * overlap the combat HUD's box at the top left, the hotbar at the bottom centre, or each other.
 */
class HelmFlightHudTest {

    private static final AccessibilityConfig CONFIG = new AccessibilityConfig(false, false, false, 1.0, true, true);
    private static final int[][] SCREENS = {
        {960, 540, 2}, {640, 360, 3}, {480, 270, 4}, {426, 240, 3}, {1920, 1080, 1},
    };
    private static final List<Component> KEYS = List.of(
            Component.translatable("voidcraft.helm.flight_view.keys_move", "V", "WASD", "Space/Shift"),
            Component.translatable("voidcraft.helm.flight_view.keys_turn", "←→", "↑↓", "ZC", "X"));

    @Test
    @DisplayName("on every screen, beside each combat HUD setting, the strip and the plot stay on screen and clear of"
            + " the HUD, the hotbar and each other")
    void theLayoutKeepsClear() {
        for (int[] screen : SCREENS) {
            for (int[] hud : huds(screen[2])) {
                HelmFlightHud.Layout layout = HelmFlightHud.Layout.of(screen[0], screen[1], hud[0], hud[1]);
                String where = screen[0] + "x" + screen[1] + " HUD " + hud[0] + "x" + hud[1] + ": " + layout;
                HelmFlightHud.Slot strip = layout.strip();
                HelmFlightHud.Slot plot = layout.plot();
                HelmFlightHud.Slot hudBox = new HelmFlightHud.Slot(0, 0, hud[0], hud[1]);
                HelmFlightHud.Slot hotbar = new HelmFlightHud.Slot(screen[0] / 2 - HelmFlightHud.HOTBAR_HALF_WIDTH,
                        screen[1] - HelmFlightHud.HOTBAR_HEIGHT, 2 * HelmFlightHud.HOTBAR_HALF_WIDTH,
                        HelmFlightHud.HOTBAR_HEIGHT);
                for (HelmFlightHud.Slot slot : List.of(strip, plot)) {
                    assertTrue(slot.x() >= 0 && slot.right() <= screen[0] && slot.y() >= 0
                            && slot.bottom() <= screen[1], "off screen: " + where);
                    assertFalse(slot.overlaps(hudBox), "over the combat HUD: " + where);
                    assertFalse(slot.overlaps(hotbar), "over the hotbar: " + where);
                }
                assertFalse(strip.overlaps(plot), "the strip over the plot: " + where);
                assertTrue(layout.plotRadius() >= HelmFlightHud.MIN_PLOT_RADIUS, where);
            }
        }
    }

    @Test
    @DisplayName("no two lines overlap and every line stays inside its panel, in every state, on every screen")
    void textStaysInsideAndApart() {
        List<HelmConsoleView> views = new ArrayList<>(HelmConsolePanelTest.representative());
        views.add(HelmConsolePanelTest.fullest());
        for (int[] screen : SCREENS) {
            for (int[] hud : huds(screen[2])) {
                HelmFlightHud.Layout layout = HelmFlightHud.Layout.of(screen[0], screen[1], hud[0], hud[1]);
                for (HelmConsoleView view : views) {
                    HelmConsolePanelTest.Recorder surface = draw(layout, view, course(50, 600));
                    List<HelmConsolePanelTest.Drawn> lines = surface.lines;
                    for (int a = 0; a < lines.size(); a++) {
                        HelmConsolePanelTest.Drawn line = lines.get(a);
                        assertTrue(inside(line, layout.strip()) || inside(line, layout.plot()),
                                "outside its panel at " + screen[0] + "x" + screen[1] + ": " + line);
                        for (int b = a + 1; b < lines.size(); b++) {
                            assertFalse(line.box().overlaps(lines.get(b).box()),
                                    line + " overlaps " + lines.get(b));
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("on 1080p at GUI scales 2 to 4 beside the compact HUD, an engaged Helm's readings and keys are whole")
    void anEngagedHelmFitsWhole() {
        for (int[] screen : List.of(SCREENS[0], SCREENS[1], SCREENS[2])) {
            int[] hud = compact(screen[2]);
            HelmConsolePanelTest.Recorder surface = draw(HelmFlightHud.Layout.of(screen[0], screen[1], hud[0],
                    hud[1]), HelmConsolePanelTest.engaged(), course(50, 600));
            assertTrue(surface.clipped.isEmpty(), screen[0] + "x" + screen[1] + " cut short: " + surface.clipped);
            assertTrue(surface.drew("voidcraft.helm.flight_view.keys_move"), "the keys are named");
            assertTrue(surface.drew("voidcraft.helm.flight_view.keys_turn"), "the keys are named");
            assertTrue(surface.text().stream().anyMatch(line -> line.contains("E4 S4 W4")), "the power split");
            assertTrue(surface.drew("voidcraft.helm.flight_view.destination"), "the destination's distance");
        }
    }

    @Test
    @DisplayName("the plot marks the destination on its bearing, pinned to the ring and saying so when it is off it")
    void thePlotMarksTheDestination() {
        HelmFlightHud.Layout layout = HelmFlightHud.Layout.of(960, 540, 0, 0);
        HelmFlightHud.Slot plot = layout.plot();
        int cx = plot.x() + HelmFlightHud.PLOT_PAD + layout.plotRadius();
        int cy = plot.y() + HelmFlightHud.PLOT_PAD + layout.plotRadius();
        // Heading 0 (+Z) and the destination 600 m along +Z: dead ahead, on a 1 km plot at 0.6 of the radius.
        HelmConsolePanelTest.Recorder ahead = draw(layout, HelmConsolePanelTest.engaged(), course(0, 600));
        int expectedY = cy - (int) Math.round(0.6 * layout.plotRadius());
        assertTrue(ahead.rects.stream().anyMatch(rect -> rect[0] == cx - 2 && rect[1] == expectedY - 2
                && rect[2] == 5 && rect[3] == 5), "a 5 px mark dead ahead at " + expectedY);
        assertTrue(ahead.text().contains("Ring 1.00 km"), ahead.text().toString());
        assertTrue(ahead.text().contains("Dest 600 m"), ahead.text().toString());
        // No course set: the plot says so.
        HelmConsolePanelTest.Recorder none = draw(layout, HelmConsolePanelTest.engaged(),
                Optional.of(HelmFlightHud.Course.of(0, 0, 0, Optional.empty())));
        assertTrue(none.drew("voidcraft.helm.flight_view.no_destination"), none.text().toString());
        // Beyond the largest ring: pinned and worded so.
        HelmConsolePanelTest.Recorder far = draw(layout, HelmConsolePanelTest.engaged(), Optional.of(
                new HelmFlightHud.Course(0, 0, 0, Optional.of(new HelmFlightHud.Point(0, 5_000)), 1_000)));
        assertTrue(far.drew("voidcraft.helm.flight_view.destination_beyond"), far.text().toString());
        // Her position unknown: the plot says that instead of guessing.
        HelmConsolePanelTest.Recorder unknown = draw(layout, HelmConsolePanelTest.engaged(), Optional.empty());
        assertTrue(unknown.drew("voidcraft.helm.flight_view.no_position"), unknown.text().toString());
    }

    @Test
    @DisplayName("the HUD's reserved box matches the contact picture's own size, shrunk above GUI scale 2")
    void theReservedBoxMatchesTheHud() {
        int[] box = HudLayout.reservedBox(2);
        assertEquals(compact(2)[0], box[0]);
        assertEquals(compact(2)[1], box[1]);
        assertEquals(compact(4)[0], HudLayout.reservedBox(4)[0]);
    }

    @Test
    @DisplayName("a heading reads as a compass does: 359.6 degrees is 0, never 360")
    void headingsWrapAtNorth() {
        assertEquals(0, HelmConsolePanel.compassDegrees(359.6));
        assertEquals(359, HelmConsolePanel.compassDegrees(359.4));
        assertEquals(212, HelmConsolePanel.compassDegrees(212.0));
    }

    @Test
    @DisplayName("the hint line names arrow keys and left-hand modifiers short")
    void keyNamesAreShort() {
        assertEquals("←", HelmFlightView.shortName("Left Arrow"));
        assertEquals("↓", HelmFlightView.shortName("Down Arrow"));
        assertEquals("Shift", HelmFlightView.shortName("Left Shift"));
        assertEquals("V", HelmFlightView.shortName("V"));
    }

    private static HelmConsolePanelTest.Recorder draw(HelmFlightHud.Layout layout, HelmConsoleView view,
            Optional<HelmFlightHud.Course> course) {
        HelmConsolePanelTest.Recorder surface = new HelmConsolePanelTest.Recorder();
        HelmFlightHud.render(surface, layout, view, PowerDistribution.BALANCED, course, KEYS, CONFIG);
        return surface;
    }

    /** Her at the origin heading +Z, flying to a point {@code ahead} m along +Z and {@code across} m to port. */
    private static Optional<HelmFlightHud.Course> course(double across, double ahead) {
        return Optional.of(HelmFlightHud.Course.of(0, 0, 0, Optional.of(new HelmFlightHud.Point(across, ahead))));
    }

    private static boolean inside(HelmConsolePanelTest.Drawn line, HelmFlightHud.Slot panel) {
        return line.x() >= panel.x() && line.x() + line.width() <= panel.right() && line.y() >= panel.y()
                && line.y() + 8 <= panel.bottom();
    }

    /** The combat HUD's box at each density, as {@link HudLayout#reservedBox} computes it, at this GUI scale. */
    private static List<int[]> huds(int guiScale) {
        float factor = HudLayout.scale(guiScale);
        int fullWidth = 6 + ContactPlotPanel.LEGEND_X + ContactPlotPanel.LEGEND_WIDTH;
        int fullHeight = 6 + Math.max(ContactPlotPanel.PLOT_HEIGHT,
                (ContactPlotPanel.MAX_LEGEND_LINES + 1) * ContactPlotPanel.LINE) + 4 * ContactPlotPanel.LINE;
        return List.of(new int[] {0, 0}, compact(guiScale),
                new int[] {(int) Math.ceil(fullWidth * factor), (int) Math.ceil(fullHeight * factor)});
    }

    private static int[] compact(int guiScale) {
        float factor = HudLayout.scale(guiScale);
        int width = 6 + ContactPlotPanel.LEGEND_X + ContactPlotPanel.COMPACT_WIDTH;
        int height = 6 + Math.max(ContactPlotPanel.PLOT_HEIGHT,
                (HudLayout.COMPACT_CONTACTS + 1) * ContactPlotPanel.LINE) + 4 * ContactPlotPanel.LINE;
        return new int[] {(int) Math.ceil(width * factor), (int) Math.ceil(height * factor)};
    }
}
