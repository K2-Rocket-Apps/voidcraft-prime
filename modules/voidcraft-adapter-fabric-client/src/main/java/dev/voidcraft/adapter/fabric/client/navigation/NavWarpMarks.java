package dev.voidcraft.adapter.fabric.client.navigation;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.navigation.NavWarpLayer;
import dev.voidcraft.contract.navigation.NavMapView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The star map's warp layer as it is drawn: the warp scanner's own signs, space closing in on a field that forms and a
 * ring left open for a wake, its arrow out where a ship went and in where one came. A scanner reads kilometres and the
 * map may be millions of them wide, so those that would lie on her own mark or on each other are moved clear, the way
 * they really lie from her, with a line back to where they are.
 */
final class NavWarpMarks {
    /** How far from her own mark they stand at least, and from each other, pixels. */
    static final double CLEAR = 18;
    static final double APART = 12;
    private static final double REACH = 9;
    private static final int FIELD = 0x5FE0BE;
    private static final int WAKE = 0x8FA8FF;

    private NavWarpMarks() {
    }

    /**
     * Where one of them lies.
     *
     * @param x across the screen, pixels
     * @param y down it
     * @param wayX the way it lies from her, or along its lane, across
     * @param wayY and down
     * @param onLane whether it lies on a lane
     */
    record Spot(double x, double y, double wayX, double wayY, boolean onLane) {
    }

    /**
     * Where each is drawn.
     *
     * @param spots where they lie, the youngest first
     * @param ship where her own mark is, or null when it is not on this map
     * @return a place for each, in the same order
     */
    static List<double[]> places(List<Spot> spots, double[] ship) {
        List<double[]> put = new ArrayList<>(spots.size());
        for (Spot spot : spots) {
            double[] at = {spot.x(), spot.y()};
            if (!free(at, put, ship)) {
                at = spot.onLane() ? along(spot, put, ship) : around(spot, put, ship);
            }
            put.add(at);
        }
        return put;
    }

    private static boolean free(double[] at, List<double[]> put, double[] ship) {
        if (ship != null && Math.hypot(at[0] - ship[0], at[1] - ship[1]) < CLEAR - 1e-6) {
            return false;
        }
        for (double[] other : put) {
            if (Math.hypot(at[0] - other[0], at[1] - other[1]) < APART - 1e-6) {
                return false;
            }
        }
        return true;
    }

    private static double[] along(Spot spot, List<double[]> put, double[] ship) {
        double[] at = {spot.x(), spot.y()};
        for (int i = 1; i <= NavMapView.MAX_WARP + 2 && !free(at, put, ship); i++) {
            at = new double[] {spot.x() + spot.wayX() * APART * i, spot.y() + spot.wayY() * APART * i};
        }
        return at;
    }

    /** Out from her, or from where it lies, first the way it lies and then to either side of that. */
    private static double[] around(Spot spot, List<double[]> put, double[] ship) {
        boolean onHer = ship != null && Math.hypot(spot.x() - ship[0], spot.y() - ship[1]) < CLEAR;
        double x = onHer ? ship[0] : spot.x();
        double y = onHer ? ship[1] : spot.y();
        double way = Math.atan2(spot.wayY(), spot.wayX());
        double[] at = {x, y};
        for (double r = onHer ? CLEAR : APART; r < 20 * APART; r += APART) {
            double step = 2 * Math.asin(APART / 2 / r);
            for (int i = 0; i * step <= Math.PI; i++) {
                for (int side = 1; side >= -1; side -= 2) {
                    at = new double[] {x + Math.cos(way + side * i * step) * r,
                            y + Math.sin(way + side * i * step) * r};
                    if (free(at, put, ship)) {
                        return at;
                    }
                }
            }
        }
        return at;
    }

    /**
     * Which of them is pointed at.
     *
     * @param places where they are drawn
     * @param x the mouse
     * @param y the mouse
     * @return its index, or -1
     */
    static int hit(List<double[]> places, double x, double y) {
        int best = -1;
        double nearest = REACH;
        for (int i = 0; i < places.size(); i++) {
            double far = Math.hypot(places.get(i)[0] - x, places.get(i)[1] - y);
            if (far <= nearest) {
                nearest = far;
                best = i;
            }
        }
        return best;
    }

    /**
     * One in her own system.
     *
     * @param x where it lies on the screen
     * @param y where it lies on the screen
     * @param at where it lies, metres
     * @param her where she is, metres, when she is on this map
     * @return it, with the way it lies from her, north up
     */
    static Spot fromHer(double x, double y, NavMapView.MapPoint at, Optional<NavMapView.MapPoint> her) {
        double dx = her.map(p -> at.x() - p.x()).orElse(0.0);
        double dz = her.map(p -> at.z() - p.z()).orElse(-1.0);
        double run = Math.hypot(dx, dz);
        return run < 1e-6 ? new Spot(x, y, 0, -1, false) : new Spot(x, y, dx / run, dz / run, false);
    }

    /** @return how many there are, in words */
    static Component count(NavMapView view) {
        int size = view.warp().size();
        return size == 1 ? Component.translatable("screen.voidcraft.nav_map.warp.one")
                : Component.translatable("screen.voidcraft.nav_map.warp", size);
    }

    /**
     * What the card beside the mouse says.
     *
     * @param mark the one pointed at
     * @return its lines: what it is, how old, which scanner read it, and the drive when that was read
     */
    static List<String> words(NavWarpLayer.Mark mark) {
        List<String> lines = new ArrayList<>(List.of(mark.line().split(" \u00b7 ")));
        if (!mark.drive().isEmpty()) {
            lines.add(1, mark.drive() + " drive");
        }
        return lines;
    }

    /**
     * Lays them out and draws them.
     *
     * @param graphics the screen's graphics
     * @param view the map
     * @param spots where they lie, in the view's order
     * @param ship where her own mark is, or null
     * @param mouseX the mouse
     * @param mouseY the mouse
     * @param t seconds
     * @return the one pointed at, or -1
     */
    static int drawAll(GuiGraphics graphics, NavMapView view, List<Spot> spots, double[] ship, double mouseX,
            double mouseY, double t) {
        List<double[]> places = places(spots, ship);
        int pointed = hit(places, mouseX, mouseY);
        draw(graphics, NavWarpLayer.of(view.warp()), spots, places, pointed, t,
                AccessibilityHolder.get().motionReduced());
        return pointed;
    }

    /**
     * Draws them.
     *
     * @param graphics the screen's graphics
     * @param marks what they are
     * @param spots where they lie
     * @param places where they are drawn
     * @param pointed the one pointed at, or -1
     * @param t seconds
     * @param still whether motion is reduced
     */
    static void draw(GuiGraphics graphics, List<NavWarpLayer.Mark> marks, List<Spot> spots, List<double[]> places,
            int pointed, double t, boolean still) {
        for (int i = 0; i < marks.size(); i++) {
            NavWarpLayer.Mark mark = marks.get(i);
            double x = places.get(i)[0];
            double y = places.get(i)[1];
            boolean field = mark.kind() == NavMapView.WarpTraceKind.FIELD;
            int hue = field ? FIELD : WAKE;
            double light = i == pointed ? 1 : mark.freshness();
            if (Math.hypot(x - spots.get(i).x(), y - spots.get(i).y()) > 4) {
                StarMapGfx.softLine(graphics, spots.get(i).x(), spots.get(i).y(), x, y, 0.8, hue, 0.1, 0.5 * light);
            }
            StarMapGfx.glow(graphics, x, y, i == pointed ? 11 : 8, hue, 0.45 * light);
            if (field) {
                for (int ring = 0; ring < 2; ring++) {
                    double fall = ((still ? 0.35 : t / 2.4) + ring / 2.0) % 1.0;
                    StarMapGfx.arc(graphics, x, y, 2.5 + 7 * (1 - fall), 0.9, 0, 2 * Math.PI, hue,
                            Math.min(1, 3 * fall * (1 - fall)) * light);
                }
                StarMapGfx.glow(graphics, x, y, 3, 0xFFFFFF, 0.9 * light);
            } else {
                boolean went = mark.kind() == NavMapView.WarpTraceKind.DEPARTED;
                StarMapGfx.arc(graphics, x, y, 4, 1, -Math.PI / 2 + 0.6, Math.PI * 1.5 - 0.6, hue, light);
                double tip = went ? y - 7 : y;
                double tail = went ? y : y - 7;
                double barb = tip + (tail - tip) * 0.4;
                StarMapGfx.softLine(graphics, x, tail, x, tip, 1, hue, light, light);
                StarMapGfx.softLine(graphics, x, tip, x - 2.2, barb, 1, hue, light, light);
                StarMapGfx.softLine(graphics, x, tip, x + 2.2, barb, 1, hue, light, light);
            }
        }
    }
}
