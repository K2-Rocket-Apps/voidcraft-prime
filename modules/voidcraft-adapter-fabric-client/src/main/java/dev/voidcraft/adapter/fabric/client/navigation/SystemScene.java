package dev.voidcraft.adapter.fabric.client.navigation;

import dev.voidcraft.client.navigation.MapNames;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.DestinationTier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The star map's full-screen 3D view of one system or one body (Issue #43, the owner's star map extra): the star
 * burning at the centre, every charted body her charts hold as its own painted cube ({@link PlanetModel}) turning where
 * it is, orbits in perspective, her ship and the ships her sensors hold. A press on a body glides the camera down to it
 * until it fills the screen, turning; a press on empty space glides back out. Drag turns the view, the wheel zooms.
 *
 * <p>Everything drawn is the view the server sent: positions are the view's own, in its frame, scaled so the system
 * fits; sizes are drawn for legibility, not to scale. The camera is the screen's alone and decides nothing.
 */
final class SystemScene {

    /** Seconds the camera takes to glide to a body or back out. */
    static final double GLIDE_SECONDS = 1.9;
    private static final double FOV = Math.toRadians(50);
    private static final double OVERVIEW_DISTANCE = 2.5;
    private static final double OVERVIEW_PITCH = 0.55;

    /** One body as drawn this frame, for picking. */
    record Drawn(int index, double x, double y, double radius, double depth) {
    }

    private final List<Drawn> drawn = new ArrayList<>();
    /** How far along a trace's way it is looked at, for the way it lies on the screen; the system is one across. */
    private static final double NEAR = 1e-3;
    private int trace = -1;

    // The camera: where it looks, how far back, its turn and tilt; and the glide it is on.
    private double targetX;
    private double targetZ;
    private double distance = OVERVIEW_DISTANCE;
    private double yaw = 0.6;
    private double pitch = OVERVIEW_PITCH;
    private double fromX;
    private double fromZ;
    private double fromDistance = OVERVIEW_DISTANCE;
    private double fromPitch = OVERVIEW_PITCH;
    private double toX;
    private double toZ;
    private double toDistance = OVERVIEW_DISTANCE;
    private double toPitch = OVERVIEW_PITCH;
    private double glideStart = -1;
    private Optional<CelestialKey> flownTo = Optional.empty();
    private double lastT;
    private float spinDrag;

    /** @return the body the camera has glided to, if any */
    Optional<CelestialKey> flownTo() {
        return flownTo;
    }

    /** Glides to a body of the view. */
    void flyTo(NavMapView view, CelestialKey key, double t) {
        for (NavMapView.MapNode node : view.children()) {
            if (node.place().key().equals(key)) {
                double scale = scale(view);
                double radius = radius(node.place().tier(), false);
                begin(node.at().x() * scale, node.at().z() * scale, radius * 3.0, 0.22, t);
                flownTo = Optional.of(key);
                return;
            }
        }
    }

    /** Glides back out to the whole system. */
    void back(double t) {
        if (flownTo.isEmpty() && glideStart < 0) {
            return;
        }
        begin(0, 0, OVERVIEW_DISTANCE, OVERVIEW_PITCH, t);
        flownTo = Optional.empty();
    }

    /** A new level: the camera starts far out and settles on it. */
    void reset(double t) {
        targetX = 0;
        targetZ = 0;
        distance = OVERVIEW_DISTANCE * 3;
        pitch = 0.9;
        begin(0, 0, OVERVIEW_DISTANCE, OVERVIEW_PITCH, t);
        flownTo = Optional.empty();
    }

    void turn(double dx, double dy) {
        yaw -= dx * 0.008;
        pitch = Math.max(0.05, Math.min(1.35, pitch + dy * 0.006));
        fromPitch = pitch;
        toPitch = pitch;
    }

    void zoom(double steps) {
        double factor = Math.pow(0.88, steps);
        distance = Math.max(0.05, Math.min(8, distance * factor));
        fromDistance = distance;
        toDistance = distance;
    }

    void spin(double dx) {
        spinDrag += (float) (dx * 0.03);
    }

    private final MapNames placed = new MapNames();

    private void begin(double x, double z, double dist, double tilt, double t) {
        fromX = targetX;
        fromZ = targetZ;
        fromDistance = distance;
        fromPitch = pitch;
        toX = x;
        toZ = z;
        toDistance = dist;
        toPitch = tilt;
        glideStart = t;
    }

    private void step(double t) {
        if (glideStart >= 0) {
            double u = Math.min(1, (t - glideStart) / GLIDE_SECONDS);
            double e = u * u * u * (u * (u * 6 - 15) + 10);
            targetX = fromX + (toX - fromX) * e;
            targetZ = fromZ + (toZ - fromZ) * e;
            distance = Math.exp(Math.log(fromDistance) + (Math.log(toDistance) - Math.log(fromDistance)) * e);
            pitch = fromPitch + (toPitch - fromPitch) * e;
            if (u >= 1) {
                glideStart = -1;
            }
        }
        // The camera drifts round slowly, faster while close, so a body is always seen turning.
        double dt = lastT == 0 ? 0 : Math.min(0.1, t - lastT);
        yaw += dt * (flownTo.isPresent() ? 0.12 : 0.03);
        lastT = t;
    }

    /** The scene's metres-to-units factor: the farthest child sits at one unit. */
    static double scale(NavMapView view) {
        double reach = 0;
        for (NavMapView.MapNode node : view.children()) {
            reach = Math.max(reach, Math.hypot(node.at().x(), node.at().z()) + node.ringMetres());
        }
        return 1.0 / Math.max(1, reach);
    }

    /** A drawn body's radius in scene units, for legibility rather than to scale. */
    static double radius(DestinationTier tier, boolean focus) {
        if (focus) {
            return tier == DestinationTier.SYSTEM ? 0.085 : 0.16;
        }
        return switch (tier) {
            case BODY -> 0.034;
            case SYSTEM -> 0.06;
            default -> 0.012;
        };
    }

    /**
     * Draws the scene.
     *
     * @param graphics where
     * @param font the screen's font
     * @param view the view
     * @param looks each body's look as the views have shown it
     * @param selected the selected body, if any
     * @param x0 the area's left
     * @param y0 its top
     * @param w its width
     * @param h its height
     * @param t the screen's clock, seconds
     */
    void draw(GuiGraphics graphics, Font font, NavMapView view, Map<CelestialKey, NavMapView.MapNode> looks,
            Optional<CelestialKey> selected, int x0, int y0, int w, int h, double t, double mouseX, double mouseY) {
        step(t);
        drawn.clear();
        double scale = scale(view);
        Camera camera = new Camera(targetX, targetZ, distance, yaw, pitch, x0 + w / 2.0, y0 + h / 2.0,
                (h / 2.0) / Math.tan(FOV / 2));
        boolean close = flownTo.isPresent() && glideStart < 0;
        double closeness = flownTo.isPresent() ? Math.min(1, Math.max(0, 1 - (distance - 0.1) / 1.2)) : 0;

        // Orbits, faded as the camera closes in on one body.
        for (NavMapView.MapNode node : view.children()) {
            double r = Math.hypot(node.at().x(), node.at().z()) * scale;
            boolean band = node.place().tier() == DestinationTier.ORBIT;
            double ring = band ? Math.max(node.ringMetres() * scale, 0.02) : r;
            if (ring <= 0.001) {
                continue;
            }
            int colour = band ? 0x5FD0FF : 0x3A7FA8;
            double alpha = (band ? 0.55 : 0.35) * (1 - closeness * 0.8);
            orbit(graphics, camera, band ? node.at().x() * scale : 0, band ? node.at().z() * scale : 0, ring, colour,
                    alpha);
        }

        // Bodies, the focus among them, far to near.
        List<Object[]> bodies = new ArrayList<>();
        bodies.add(new Object[] {-1, 0.0, 0.0, radius(view.focus().tier(), true), view.focus()});
        for (int i = 0; i < view.children().size(); i++) {
            NavMapView.MapNode node = view.children().get(i);
            if (node.place().tier() == DestinationTier.ORBIT) {
                continue;
            }
            bodies.add(new Object[] {i, node.at().x() * scale, node.at().z() * scale,
                radius(node.place().tier(), false), node.place()});
        }
        List<Name> names = new ArrayList<>();
        List<MapNames.Disc> discs = new ArrayList<>();
        bodies.sort(Comparator.comparingDouble((Object[] b) -> -camera.depth((double) b[1], 0, (double) b[2])));
        for (Object[] b : bodies) {
            int index = (int) b[0];
            double bx = (double) b[1];
            double bz = (double) b[2];
            double radius = (double) b[3];
            NavMapView.Place place = (NavMapView.Place) b[4];
            Optional<double[]> at = camera.project(bx, 0, bz);
            if (at.isEmpty()) {
                continue;
            }
            double px = at.get()[0];
            double py = at.get()[1];
            double pr = radius / at.get()[2] * camera.focal;
            if (pr > Math.max(w, h) * 3) {
                continue;
            }
            boolean isSelected = selected.filter(place.key()::equals).isPresent();
            boolean isFlown = flownTo.filter(place.key()::equals).isPresent();
            double dim = flownTo.isPresent() && !isFlown ? 1 - 0.6 * closeness : 1;
            if (place.tier() == DestinationTier.SYSTEM) {
                star(graphics, px, py, Math.max(4, pr), 0xFFD27A, t, dim);
            } else {
                NavMapView.MapNode look = looks.get(place.key());
                int tint = look == null ? 0x7FB8E0 : look.tintRgb();
                // Full detail only where her charts hold the body surveyed; otherwise its silhouette in its tint.
                boolean surveyed = place.level() == dev.voidcraft.model.navigation.ChartLevel.SURVEYED;
                double atmosphere = Math.max(6, pr * 1.7);
                StarMapGfx.glow(graphics, px, py, atmosphere, tint, 0.28 * dim);
                if (isFlown) {
                    StarMapGfx.glow(graphics, px, py, pr * 2.6, tint, 0.18);
                }
                float half = (float) Math.max(3, pr * 0.62);
                float spin = (float) (t * (isFlown ? 0.32 : 0.45) + index * 1.7) + (isFlown ? spinDrag : 0);
                PlanetModel.draw(graphics, place.key(), look == null || !surveyed ? Optional.empty()
                        : look.category(), surveyed ? tint : StarMapGfx.mix(tint, 0x101820, 0.55), (float) px,
                        (float) py, half, spin, -0.38f);
                boolean hovered = Math.hypot(mouseX - px, mouseY - py) <= Math.max(8, pr) + 4 && !isFlown;
                if (hovered) {
                    double r = Math.max(10, pr) + 5 + 2 * Math.sin(t * 6);
                    corners(graphics, px, py, r, 0xFF7FE6FF);
                    graphics.drawString(font, "PRESS TO FLY", (int) (px - font.width("PRESS TO FLY") / 2.0),
                            (int) (py + r + 4), 0xC07FE6FF);
                }
                if (isSelected && !isFlown) {
                    double pulse = 1 + 0.08 * Math.sin(t * 4);
                    StarMapGfx.arc(graphics, px, py, (pr + 6) * pulse, 1.2, 0, 2 * Math.PI, 0xFFC24D, 0.9);
                }
            }
            if (index >= 0) {
                drawn.add(new Drawn(index, px, py, Math.max(8, pr), at.get()[2]));
            }
            if (!close || !isFlown) {
                String label = place.name().toUpperCase(Locale.ROOT);
                int colour = isSelected ? 0xFFFFC24D : 0xFFBFE8FF;
                int alpha = (int) Math.round(255 * Math.max(0.25, dim));
                boolean charted = place.tier() != DestinationTier.SYSTEM
                        && place.level() != dev.voidcraft.model.navigation.ChartLevel.SURVEYED;
                String second = charted ? "UNSURVEYED" : "";
                names.add(isSelected ? 0 : names.size(), new Name(new MapNames.Want(place.key().toString(), px, py,
                        Math.max(6, pr * 0.8) + 3, Math.max(font.width(label), font.width(second)),
                        charted ? 19 : 9), label, second, (alpha << 24) | (colour & 0xFFFFFF)));
            }
            discs.add(new MapNames.Disc(px, py, place.tier() == DestinationTier.SYSTEM ? Math.max(4, pr) + 2
                    : Math.max(5, pr * 0.8)));
        }

        // Her ship and the ships her sensors hold.
        view.shipAt().flatMap(at -> camera.project(at.x() * scale, 0, at.z() * scale)).ifPresent(p -> {
            StarMapGfx.glow(graphics, p[0], p[1], 10, 0x60FF90, 0.6);
            StarMapGfx.triangle(graphics, p[0], p[1] - 6, p[0] - 4, p[1] + 4, p[0] + 4, p[1] + 4, 0xFF60FF90);
            names.add(0, new Name(new MapNames.Want("you", p[0], p[1], 7, font.width("YOU"), 9), "YOU", "",
                    0xFF60FF90));
        });
        names(graphics, font, names, discs, new MapNames.Area(x0, y0, w, h));
        for (NavMapView.MapContact contact : view.contacts()) {
            camera.project(contact.at().x() * scale, 0, contact.at().z() * scale).ifPresent(p -> {
                int rgb = switch (contact.relation()) {
                    case HOSTILE -> 0xFF5A48;
                    case FRIENDLY -> 0x60FF90;
                    case NEUTRAL -> 0xFFB040;
                    case UNKNOWN -> 0xA0A8B0;
                };
                StarMapGfx.glow(graphics, p[0], p[1], 7, rgb, 0.5);
                StarMapGfx.triangle(graphics, p[0], p[1] - 3, p[0] - 3, p[1], p[0] + 3, p[1], 0xFF000000 | rgb);
                StarMapGfx.triangle(graphics, p[0], p[1] + 3, p[0] - 3, p[1], p[0] + 3, p[1], 0xFF000000 | rgb);
            });
        }
        warp(graphics, view, camera, scale, mouseX, mouseY, t);
    }

    /** A name to print: where it wants to be, its words, a second line under them, and its colour. */
    private record Name(MapNames.Want want, String words, String second, int argb) {
    }

    /** Every name, clear of the others and of the bodies; one that had to move has a thin line back to its mark. */
    private void names(GuiGraphics graphics, Font font, List<Name> names, List<MapNames.Disc> discs,
            MapNames.Area area) {
        List<MapNames.Spot> spots = placed.place(names.stream().map(Name::want).toList(), discs, area);
        for (int i = 0; i < spots.size(); i++) {
            Name name = names.get(i);
            MapNames.Spot spot = spots.get(i);
            if (spot.away() > 0) {
                double toX = Math.max(spot.x() - 2, Math.min(spot.x() + name.want().width() + 1, name.want().x()));
                double toY = Math.max(spot.y() - 1, Math.min(spot.y() + name.want().height(), name.want().y()));
                StarMapGfx.softLine(graphics, name.want().x(), name.want().y(), toX, toY, 0.8, name.argb() & 0xFFFFFF,
                        0.8, 0.8);
            }
            // Left of its mark, both lines end at it.
            double right = spot.x() + name.want().width();
            boolean left = right <= name.want().x();
            graphics.drawString(font, name.words(), (int) (left ? right - font.width(name.words()) : spot.x()),
                    (int) spot.y(), name.argb());
            if (!name.second().isEmpty()) {
                graphics.drawString(font, name.second(), (int) (left ? right - font.width(name.second()) : spot.x()),
                        (int) spot.y() + 10, 0xA0FFC870);
            }
        }
    }

    /** The warp layer, each trace the way it lies from her as the camera stands now. */
    private void warp(GuiGraphics graphics, NavMapView view, Camera camera, double scale, double mouseX,
            double mouseY, double t) {
        trace = -1;
        if (view.warp().isEmpty()) {
            return;
        }
        double[] ship = view.shipAt().flatMap(at -> camera.project(at.x() * scale, 0, at.z() * scale)).orElse(null);
        List<NavWarpMarks.Spot> spots = new ArrayList<>();
        for (NavMapView.MapWarpTrace each : view.warp()) {
            Optional<double[]> at = camera.project(each.at().x() * scale, 0, each.at().z() * scale);
            if (at.isEmpty()) {
                // Behind the camera: kept in the list, so that each keeps its place in it, and off the screen.
                spots.add(new NavWarpMarks.Spot(-10_000, -10_000 - 40 * spots.size(), 0, -1, false));
                continue;
            }
            NavWarpMarks.Spot flat = NavWarpMarks.fromHer(0, 0, each.at(), view.shipAt());
            double[] from = at.get();
            double[] on = camera.project(each.at().x() * scale + flat.wayX() * NEAR, 0,
                    each.at().z() * scale + flat.wayY() * NEAR).orElse(from);
            double run = Math.max(1e-9, Math.hypot(on[0] - from[0], on[1] - from[1]));
            spots.add(new NavWarpMarks.Spot(from[0], from[1], (on[0] - from[0]) / run, (on[1] - from[1]) / run,
                    false));
        }
        trace = NavWarpMarks.drawAll(graphics, view, spots, ship, mouseX, mouseY, t);
    }

    /** @return the warp trace pointed at when it was last drawn, or -1 */
    int trace() {
        return trace;
    }

    private static void corners(GuiGraphics graphics, double x, double y, double r, int argb) {
        int x0 = (int) Math.round(x - r);
        int x1 = (int) Math.round(x + r);
        int y0 = (int) Math.round(y - r);
        int y1 = (int) Math.round(y + r);
        int arm = Math.max(4, (int) Math.round(r / 2.5));
        graphics.fill(x0, y0, x0 + arm, y0 + 1, argb);
        graphics.fill(x0, y0, x0 + 1, y0 + arm, argb);
        graphics.fill(x1 - arm, y0, x1, y0 + 1, argb);
        graphics.fill(x1 - 1, y0, x1, y0 + arm, argb);
        graphics.fill(x0, y1 - 1, x0 + arm, y1, argb);
        graphics.fill(x0, y1 - arm, x0 + 1, y1, argb);
        graphics.fill(x1 - arm, y1 - 1, x1, y1, argb);
        graphics.fill(x1 - 1, y1 - arm, x1, y1, argb);
    }

    /** @return the camera's turn, radians, for the backdrop's parallax */
    double yaw() {
        return yaw;
    }

    /** @return the camera's tilt, radians, for the backdrop's parallax */
    double pitch() {
        return pitch;
    }

    /** @return the body drawn nearest the camera under a point, if any */
    Optional<Integer> hit(double mouseX, double mouseY) {
        Drawn best = null;
        for (Drawn d : drawn) {
            if (Math.hypot(mouseX - d.x(), mouseY - d.y()) <= d.radius() + 4
                    && (best == null || d.depth() < best.depth())) {
                best = d;
            }
        }
        return Optional.ofNullable(best).map(Drawn::index);
    }

    private static void orbit(GuiGraphics graphics, Camera camera, double cx, double cz, double r, int colour,
            double alpha) {
        int segments = 96;
        double[] last = null;
        for (int i = 0; i <= segments; i++) {
            double a = 2 * Math.PI * i / segments;
            Optional<double[]> p = camera.project(cx + Math.cos(a) * r, 0, cz + Math.sin(a) * r);
            if (p.isPresent() && last != null) {
                StarMapGfx.softLine(graphics, last[0], last[1], p.get()[0], p.get()[1], 1.0, colour, alpha, alpha);
            }
            last = p.orElse(null);
        }
    }

    private static void star(GuiGraphics graphics, double x, double y, double radius, int tint, double t,
            double dim) {
        StarMapGfx.glow(graphics, x, y, radius * 7, tint, 0.22 * dim);
        StarMapGfx.glow(graphics, x, y, radius * 3, tint, 0.6 * dim);
        double spin = t * 0.12;
        for (int k = 0; k < 6; k++) {
            double a = spin + k * Math.PI / 6;
            double length = radius * (k % 2 == 0 ? 5 : 3);
            StarMapGfx.softLine(graphics, x - Math.cos(a) * length, y - Math.sin(a) * length,
                    x + Math.cos(a) * length, y + Math.sin(a) * length, 1.2, 0xFFFFFF, 0.55 * dim, 0.0);
        }
        StarMapGfx.disc(graphics, x, y, radius, 0xFFFFFF, StarMapGfx.mix(tint, 0xFFFFFF, 0.35), 0, 0, 0);
    }

    /** A perspective camera looking at its target from {@code distance} back, turned and tilted. */
    private static final class Camera {
        final double ex;
        final double ey;
        final double ez;
        final double[] forward;
        final double[] right;
        final double[] up;
        final double cx;
        final double cy;
        final double focal;

        Camera(double tx, double tz, double distance, double yaw, double pitch, double cx, double cy, double focal) {
            this.ex = tx + distance * Math.cos(pitch) * Math.sin(yaw);
            this.ey = distance * Math.sin(pitch);
            this.ez = tz + distance * Math.cos(pitch) * Math.cos(yaw);
            double fx = tx - ex;
            double fy = -ey;
            double fz = tz - ez;
            double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
            forward = new double[] {fx / fl, fy / fl, fz / fl};
            // right = forward x world up; up = right x forward.
            double rx = -forward[2];
            double rz = forward[0];
            double rl = Math.max(1e-9, Math.hypot(rx, rz));
            right = new double[] {rx / rl, 0, rz / rl};
            up = new double[] {right[1] * forward[2] - right[2] * forward[1],
                right[2] * forward[0] - right[0] * forward[2], right[0] * forward[1] - right[1] * forward[0]};
            this.cx = cx;
            this.cy = cy;
            this.focal = focal;
        }

        double depth(double x, double y, double z) {
            return (x - ex) * forward[0] + (y - ey) * forward[1] + (z - ez) * forward[2];
        }

        /** @return screen x, y and depth, or empty behind the camera */
        Optional<double[]> project(double x, double y, double z) {
            double dx = x - ex;
            double dy = y - ey;
            double dz = z - ez;
            double d = dx * forward[0] + dy * forward[1] + dz * forward[2];
            if (d < 0.02) {
                return Optional.empty();
            }
            double sx = (dx * right[0] + dy * right[1] + dz * right[2]) / d * focal;
            double sy = (dx * up[0] + dy * up[1] + dz * up[2]) / d * focal;
            return Optional.of(new double[] {cx + sx, cy - sy, d});
        }
    }
}
