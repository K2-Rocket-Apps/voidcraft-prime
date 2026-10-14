package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.tactical.PlotGlobe;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The radar globe in a rectangle of a screen: the Tactical console's Plot page drawn in three dimensions (ADR-0131
 * Amendment 1), with the seat HUD's own pen so the console's globe and the cockpit's read alike.
 *
 * <p>It draws a {@link PlotGlobe} picture and nothing else: rings for the equator and two latitudes either side, a
 * ring at half range, north marked at the globe's front, the own ship at its centre, and each blip at the place the
 * report's disclosed fields put it. A positioned contact stands on a stalk from the equator, so its height above or
 * below the ship reads as height; a bearing-only contact is a strobe on the equator, placed by its range band's
 * share of the bands, not to the caption's scale. Blips on the far side are drawn fainter, aged ones fade as on the 2D
 * plot, and a degraded or stale track is drawn hollow. A contact's colour is its disclosed relation's, and unknown when
 * none was disclosed. A lock the seat holds in any state but released is ringed; the rows beside the globe name its
 * state.
 */
public final class GlobeProjector {

    private GlobeProjector() {
    }

    /**
     * Draws the globe, clipped to the rectangle.
     *
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param window the game window, for whole-pixel lines
     * @param x0 the rectangle's left edge, GUI pixels
     * @param y0 its top
     * @param x1 its right edge
     * @param y1 its bottom
     * @param picture the globe's picture, from {@link PlotGlobe#of}
     * @param stale whether the report it came from is older than its refresh
     * @param accessibility the client's accessibility settings
     * @param nowMs the client's clock, for the sweep
     * @return where the north mark stands, {x, y} in GUI pixels, for the caller to label in its own type
     */
    public static double[] draw(GuiGraphics graphics, Font font, Window window, int x0, int y0, int x1, int y1,
            RadarGlobe.Picture picture, boolean stale, AccessibilityConfig accessibility, long nowMs) {
        Objects.requireNonNull(picture, "picture");
        HudInk ink = new HudInk(graphics, font, window);
        double cx = (x0 + x1) / 2.0;
        double cy = (y0 + y1) / 2.0;
        double radius = Math.min(x1 - x0, y1 - y0) * 0.42;
        double sin = Math.sin(PlotGlobe.TILT_RADIANS);
        double cos = Math.cos(PlotGlobe.TILT_RADIANS);
        double strength = stale ? 0.45 : 0.95;
        graphics.enableScissor(x0, y0, x1, y1);
        ink.begin();
        try {
            ink.frame(x0, y0, x1, y1, Math.min(8.0, radius * 0.1), 1.0, 0.8, HudInk.INK);
            // The sphere's outline, its equator and two latitudes either side: rings seen from above and behind.
            ink.ellipse(cx, cy, radius, radius, HudInk.DIM, 0.35 * strength);
            ink.ellipse(cx, cy, radius, radius * sin, HudInk.INK, 0.7 * strength);
            ink.ellipse(cx, cy, radius * 0.5, radius * 0.5 * sin, HudInk.DIM, 0.4 * strength);
            for (double latitude : new double[] {-55, -25, 25, 55}) {
                double lat = Math.toRadians(latitude);
                ink.ellipse(cx, cy - Math.sin(lat) * cos * radius, Math.cos(lat) * radius,
                        Math.cos(lat) * sin * radius, HudInk.DIM, 0.22 * strength);
            }
            // The axes on the equator, north the bright one, as on the 2D plot.
            PlotGlobe.Point north = PlotGlobe.project(0, 0, 1);
            PlotGlobe.Point south = PlotGlobe.project(0, 0, -1);
            ink.line(cx, cy, cx + north.x() * radius, cy + north.y() * radius, HudInk.INK, 0.7 * strength);
            ink.hair(cx, cy, cx + south.x() * radius, cy + south.y() * radius, HudInk.DIM, 0.4 * strength);
            ink.hair(cx - radius, cy, cx + radius, cy, HudInk.DIM, 0.4 * strength);
            if (!accessibility.motionReduced()) {
                double sweep = nowMs / 1000.0 * 1.6;
                PlotGlobe.Point beam = PlotGlobe.project(Math.sin(sweep), 0, Math.cos(sweep));
                ink.line(cx, cy, cx + beam.x() * radius, cy + beam.y() * radius, HudInk.GLOW, 0.45 * strength);
            }
            ink.dot(cx, cy, 2.0, HudInk.AMBER, strength);
            // The far side first, so a near blip is drawn over a far one.
            for (int pass = 0; pass < 2; pass++) {
                for (RadarGlobe.Blip blip : picture.blips()) {
                    PlotGlobe.Point head = PlotGlobe.project(blip.x(), blip.y(), blip.z());
                    boolean far = head.depth() > 0;
                    if (far != (pass == 0)) {
                        continue;
                    }
                    int rgb = ConsolePalette.stateArgb(TacticalOverlay.colourStateOf(blip.relation().orElse(null)),
                            accessibility) & 0xFFFFFF;
                    double alpha = strength * blip.fade() * (far ? 0.55 : 1.0) * (blip.beyond() ? 0.6 : 1.0);
                    double hx = cx + head.x() * radius;
                    double hy = cy + head.y() * radius;
                    PlotGlobe.Point foot = PlotGlobe.project(blip.x(), 0, blip.z());
                    double fy = cy + foot.y() * radius;
                    if (blip.kind() == RadarGlobe.Kind.POSITIONED && Math.abs(hy - fy) > 1.0) {
                        ink.hair(hx, fy, hx, hy, rgb, alpha * 0.6);
                        ink.ellipse(hx, fy, 2.0, 2.0 * sin, rgb, alpha * 0.5);
                    }
                    if (blip.kind() == RadarGlobe.Kind.BEARING) {
                        // A strobe: a short dash along the bearing, not a point, because no point was disclosed.
                        double length = Math.hypot(head.x(), head.y());
                        double ux = length < 1e-6 ? 0 : head.x() / length;
                        double uy = length < 1e-6 ? 0 : head.y() / length;
                        ink.line(hx - ux * 5, hy - uy * 5, hx + ux * 5, hy + uy * 5, rgb, alpha);
                    } else if (blip.dashed()) {
                        // A degraded or stale track: hollow, as the plot and the overlay dash it.
                        ink.arc(hx, hy, blip.selected() ? 3.0 : 2.2, 0, 2 * Math.PI, rgb, alpha);
                    } else {
                        ink.dot(hx, hy, blip.selected() ? 3.0 : 2.0, rgb, alpha);
                    }
                    if (blip.locked()) {
                        ink.arc(hx, hy, 5.5, 0, 2 * Math.PI, rgb, alpha * 0.8);
                    }
                    if (blip.selected()) {
                        ink.ellipse(hx, fy, 7.0, 7.0 * sin, HudInk.AMBER, alpha);
                    }
                }
            }
        } finally {
            ink.end();
            graphics.disableScissor();
        }
        PlotGlobe.Point north = PlotGlobe.project(0, 0, 1);
        return new double[] {cx + north.x() * radius, cy + north.y() * radius};
    }
}
