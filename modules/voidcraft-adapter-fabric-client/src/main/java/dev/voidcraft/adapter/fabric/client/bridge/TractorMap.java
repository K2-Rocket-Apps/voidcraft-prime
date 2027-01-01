package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Align;
import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Size;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Blip;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Cone;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Relation;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;

/**
 * The Tractor console's map: every ship this seat's sensors hold, from above with own ship's bow up, where the emitters
 * reach and whom the beams hold.
 */
final class TractorMap {

    private static final double HALF = Math.PI / 4.0;

    private TractorMap() {
    }

    /** Where the map itself is, under its heading. */
    static Box field(Box panel) {
        return new Box(panel.x() + 4, panel.y() + TractorConsoleLayout.HEAD, panel.w() - 8,
                panel.h() - TractorConsoleLayout.HEAD - 4);
    }

    private static double scale(Box field, TractorConsoleView view) {
        return (Math.min(field.w(), field.h()) / 2.0 - 4.0) / view.mapRange();
    }

    /** Where a ship is drawn: past the map's edge, at the edge. */
    static double[] place(Box field, TractorConsoleView view, Blip blip) {
        double scale = scale(field, view);
        double x = blip.right() * scale;
        double y = -blip.ahead() * scale;
        double over = Math.max(1.0, Math.max(Math.abs(x) / (field.w() / 2.0 - 5.0),
                Math.abs(y) / (field.h() / 2.0 - 5.0)));
        return new double[] {field.x() + field.w() / 2.0 + x / over, field.y() + field.h() / 2.0 + y / over, over};
    }

    /** @return the place in the view's list of the ship under a point */
    static OptionalInt at(Box panel, TractorConsoleView view, double x, double y) {
        Box field = field(panel);
        int found = -1;
        double nearest = 8.0;
        for (int i = 0; i < view.blips().size(); i++) {
            double[] place = place(field, view, view.blips().get(i));
            double away = Math.hypot(place[0] - x, place[1] - y);
            if (away < nearest) {
                nearest = away;
                found = i;
            }
        }
        return found < 0 ? OptionalInt.empty() : OptionalInt.of(found);
    }

    static void draw(HoloInk ink, Box panel, TractorConsoleView view, double now) {
        Box field = field(panel);
        double scale = scale(field, view);
        double cx = field.x() + field.w() / 2.0;
        double cy = field.y() + field.h() / 2.0;
        ink.text(TractorConsoleWords.say("range", Math.round(view.mapRange())), panel.right() - 8,
                panel.y() + (TractorConsoleLayout.HEAD - ink.height(Size.CAPTION)) / 2.0, HoloPen.DIM, Align.RIGHT,
                Size.CAPTION);
        ink.clip(field.x(), field.y(), field.w(), field.h());
        ink.additive();
        for (int i = 1; i <= 4; i++) {
            ink.ring(cx, cy, view.mapRange() * scale * i / 2.0, HoloPen.CYAN, i == 2 ? 0.3 : 0.12, 0.5);
        }
        ink.hair(field.x(), cy, field.right(), cy, HoloPen.CYAN, 0.12);
        ink.hair(cx, field.y(), cx, field.bottom(), HoloPen.CYAN, 0.12);
        for (Cone cone : view.cones()) {
            cone(ink, cx, cy, scale, cone);
        }
        for (Blip blip : view.blips()) {
            if (blip.group() > 0) {
                double[] at = place(field, view, blip);
                beam(ink, cx, cy, at[0], at[1], now);
            }
        }
        for (Blip blip : view.blips()) {
            if (blip.picked() && blip.group() == 0) {
                aim(ink, cx, cy, place(field, view, blip), view.reaching());
            }
        }
        ownShip(ink, cx, cy);
        for (Blip blip : view.blips()) {
            double[] at = place(field, view, blip);
            blip(ink, at[0], at[1], blip, at[2] > 1.0 ? 0.5 : 1.0);
        }
        names(ink, field, view);
        ink.unclip();
    }

    private static void cone(HoloInk ink, double cx, double cy, double scale, Cone cone) {
        double x = cx + cone.right() * scale;
        double y = cy - cone.ahead() * scale;
        double r = cone.range() * scale;
        double facing = cone.bearing() - Math.PI / 2.0;
        int steps = 10;
        double[] fan = new double[2 * (steps + 2)];
        fan[0] = x;
        fan[1] = y;
        for (int i = 0; i <= steps; i++) {
            double a = facing - HALF + 2.0 * HALF * i / steps;
            fan[2 + 2 * i] = x + Math.cos(a) * r;
            fan[3 + 2 * i] = y + Math.sin(a) * r;
        }
        ink.polygon(fan, TractorEmitterIcon.BLUE, cone.picked() ? 0.08 : 0.03);
        ink.arc(x, y, r, facing - HALF, facing + HALF, TractorEmitterIcon.BLUE, cone.picked() ? 0.5 : 0.2, 0.5);
        ink.hair(x, y, fan[2], fan[3], TractorEmitterIcon.BLUE, cone.picked() ? 0.3 : 0.1);
        ink.hair(x, y, fan[2 * steps + 2], fan[2 * steps + 3], TractorEmitterIcon.BLUE, cone.picked() ? 0.3 : 0.1);
    }

    /** A dashed line to the ship that is picked and not held: blue if an emitter reaches her, amber if none. */
    private static void aim(HoloInk ink, double ax, double ay, double[] to, int reaching) {
        double length = Math.hypot(to[0] - ax, to[1] - ay);
        for (double at = 8.0; at + 3.0 < length - 8.0; at += 6.0) {
            double u = at / length;
            double v = (at + 3.0) / length;
            ink.hair(ax + (to[0] - ax) * u, ay + (to[1] - ay) * u, ax + (to[0] - ax) * v, ay + (to[1] - ay) * v,
                    reaching == 0 ? HoloPen.AMBER : TractorEmitterIcon.BLUE, 0.8);
        }
    }

    private static void beam(HoloInk ink, double ax, double ay, double bx, double by, double now) {
        ink.line(ax, ay, bx, by, TractorEmitterIcon.BLUE, 0.8, 1.2);
        double run = now * 0.8 - Math.floor(now * 0.8);
        for (int i = 0; i < 4; i++) {
            double u = 1.0 - (i + run) / 4.0;
            ink.bloom(ax + (bx - ax) * u, ay + (by - ay) * u, 3.0, TractorEmitterIcon.WHITE, 0.8);
        }
    }

    private static void ownShip(HoloInk ink, double x, double y) {
        double[] hull = {x, y - 6, x + 3.4, y + 1, x + 3.4, y + 5, x - 3.4, y + 5, x - 3.4, y + 1};
        ink.polygon(hull, HoloPen.WHITE, 0.5);
        for (int i = 0; i < 5; i++) {
            int j = (i + 1) % 5;
            ink.line(hull[i * 2], hull[i * 2 + 1], hull[j * 2], hull[j * 2 + 1], HoloPen.WHITE, 0.9, 0.6);
        }
    }

    /** Each relation has its own shape, so that it is told apart without its colour. */
    private static void blip(HoloInk ink, double x, double y, Blip blip, double strength) {
        int rgb = colour(blip.relation());
        ink.bloom(x, y, 6, rgb, 0.4 * strength);
        switch (blip.relation()) {
            case FRIEND -> ink.ring(x, y, 2.8, rgb, strength, 0.9);
            case NEUTRAL -> outline(ink, rgb, strength, x - 2.6, y - 2.6, x + 2.6, y - 2.6, x + 2.6, y + 2.6, x - 2.6,
                    y + 2.6);
            case HOSTILE -> outline(ink, rgb, strength, x, y - 3.6, x + 3.6, y, x, y + 3.6, x - 3.6, y);
            case UNKNOWN -> outline(ink, rgb, strength, x, y - 3.2, x + 3.0, y + 2.4, x - 3.0, y + 2.4);
        }
        if (blip.listed()) {
            ink.arc(x, y, 5.6, -0.6, 0.6, HoloPen.GREEN, strength, 0.7);
            ink.arc(x, y, 5.6, Math.PI - 0.6, Math.PI + 0.6, HoloPen.GREEN, strength, 0.7);
        }
        if (blip.picked()) {
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI / 2.0 + 0.35;
                ink.arc(x, y, 7.4, a, a + 0.87, TractorHoloPage.ACCENT, 1.0, 0.9);
            }
        }
    }

    private static void outline(HoloInk ink, int rgb, double strength, double... xy) {
        for (int i = 0; i < xy.length; i += 2) {
            int j = (i + 2) % xy.length;
            ink.line(xy[i], xy[i + 1], xy[j], xy[j + 1], rgb, strength, 0.8);
        }
    }

    private static int colour(Relation relation) {
        return switch (relation) {
            case FRIEND -> HoloPen.GREEN;
            case NEUTRAL -> HoloPen.CYAN;
            case HOSTILE -> HoloPen.RED;
            case UNKNOWN -> HoloPen.AMBER;
        };
    }

    /** Names, the target's first, then who is held, then the nearest: each where there is room, or not at all. */
    private static void names(HoloInk ink, Box field, TractorConsoleView view) {
        List<Blip> order = new ArrayList<>(view.blips());
        order.sort(Comparator.comparing((Blip blip) -> !blip.picked()).thenComparing(blip -> blip.group() == 0)
                .thenComparingDouble(blip -> Math.hypot(blip.right(), blip.ahead())));
        List<double[]> taken = new ArrayList<>();
        double h = ink.height(Size.CAPTION);
        for (Blip blip : order) {
            double[] at = place(field, view, blip);
            Component name = ink.fit(blip.name(), 90.0, Size.CAPTION);
            double w = ink.width(name, Size.CAPTION);
            double[][] spots = {{at[0] + 9, at[1] - h / 2.0}, {at[0] - 9 - w, at[1] - h / 2.0},
                {at[0] - w / 2.0, at[1] + 9}, {at[0] - w / 2.0, at[1] - 9 - h}};
            for (double[] spot : spots) {
                double[] box = {spot[0], spot[1], spot[0] + w, spot[1] + h};
                boolean free = box[0] >= field.x() && box[1] >= field.y() && box[2] <= field.right()
                        && box[3] <= field.bottom() && taken.stream().noneMatch(other -> box[0] < other[2]
                        && other[0] < box[2] && box[1] < other[3] && other[1] < box[3]);
                if (free) {
                    taken.add(box);
                    ink.text(name, spot[0], spot[1], blip.picked() ? HoloPen.WHITE : HoloPen.TEXT, Align.LEFT,
                            Size.CAPTION);
                    break;
                }
            }
        }
    }
}
