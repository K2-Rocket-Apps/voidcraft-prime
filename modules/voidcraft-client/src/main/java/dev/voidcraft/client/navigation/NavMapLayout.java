package dev.voidcraft.client.navigation;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the Helm map draws one view (ADR-0169 D7): every child's pixel, the ship's, each orbit's ring, and the scale
 * bar, for a map area, a zoom and a pan. Pure and allocation-bounded by the view's own caps, so the screen does no
 * geometry of its own and a test can check every frame and scale without a game.
 *
 * <p>The scale fits the farthest child (or the ship, or an orbit's ring) inside the area at zoom 1; zoom multiplies
 * it within {@link #MIN_ZOOM} and {@link #MAX_ZOOM}. A surface chart is laid out as ADR-0163's atlas of six faces,
 * 3 by 2, each face centred on its own chart origin.
 */
public final class NavMapLayout {

    /** The least zoom. */
    public static final double MIN_ZOOM = 0.25;
    /** The greatest zoom. */
    public static final double MAX_ZOOM = 64.0;

    /**
     * One child where it is drawn.
     *
     * @param index its index in the view's children
     * @param x the pixel x
     * @param y the pixel y
     * @param ringPixels an orbit's ring radius in pixels, zero otherwise
     */
    public record Placed(int index, int x, int y, int ringPixels) {
    }

    /**
     * The layout.
     *
     * @param placed every child
     * @param ship the ship, when she is in this frame
     * @param metresPerPixel how many frame metres one pixel is
     * @param scaleBarPixels how long the scale bar is
     * @param scaleBarLabel what the scale bar says
     * @param faceCells for a surface chart, each face's cell as {x, y, size} in pixels, in face order; empty otherwise
     */
    public record Frame(List<Placed> placed, Optional<int[]> ship, double metresPerPixel, int scaleBarPixels,
            String scaleBarLabel, List<int[]> faceCells) {
        public Frame {
            placed = List.copyOf(placed);
            faceCells = List.copyOf(faceCells);
        }

        /**
         * @param px a pixel x
         * @param py a pixel y
         * @param radius how close counts
         * @return the index of the nearest child within {@code radius}, if any
         */
        public Optional<Integer> hit(double px, double py, double radius) {
            Placed best = null;
            double bestDistance = radius * radius;
            for (Placed each : placed) {
                double dx = each.x() - px;
                double dy = each.y() - py;
                double distance = dx * dx + dy * dy;
                if (distance <= bestDistance) {
                    best = each;
                    bestDistance = distance;
                }
            }
            return Optional.ofNullable(best).map(Placed::index);
        }
    }

    private NavMapLayout() {
    }

    /**
     * @param zoom a zoom
     * @return it, within bounds
     */
    public static double clampZoom(double zoom) {
        return Double.isFinite(zoom) ? Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom)) : 1.0;
    }

    /**
     * Lays a view out.
     *
     * @param view the view
     * @param x the map area's left
     * @param y the map area's top
     * @param width its width
     * @param height its height
     * @param zoom the zoom, clamped
     * @param panX the pan, pixels
     * @param panY the pan, pixels
     * @return the frame
     */
    public static Frame layout(NavMapView view, int x, int y, int width, int height, double zoom, int panX,
            int panY) {
        Objects.requireNonNull(view, "view");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("a map area has a size");
        }
        double scaleZoom = clampZoom(zoom);
        if (view.frame() == NavMapView.Frame.SURFACE_CHART) {
            return atlas(view, x, y, width, height, scaleZoom, panX, panY);
        }
        double reach = 0;
        for (NavMapView.MapNode node : view.children()) {
            reach = Math.max(reach, Math.hypot(node.at().x(), node.at().z()) + node.ringMetres());
        }
        if (view.shipAt().isPresent()) {
            reach = Math.max(reach, Math.hypot(view.shipAt().get().x(), view.shipAt().get().z()));
        }
        if (reach <= 0) {
            reach = 1;
        }
        double half = Math.min(width, height) / 2.0 * 0.85;
        double pixelsPerMetre = half / reach * scaleZoom;
        int cx = x + width / 2 + panX;
        int cy = y + height / 2 + panY;
        List<Placed> placed = new ArrayList<>(view.children().size());
        for (int i = 0; i < view.children().size(); i++) {
            NavMapView.MapNode node = view.children().get(i);
            placed.add(new Placed(i, pixel(cx, node.at().x(), pixelsPerMetre), pixel(cy, node.at().z(),
                    pixelsPerMetre), (int) Math.min(100_000, Math.round(node.ringMetres() * pixelsPerMetre))));
        }
        Optional<int[]> ship = view.shipAt().map(at -> new int[] {pixel(cx, at.x(), pixelsPerMetre),
                pixel(cy, at.z(), pixelsPerMetre)});
        return scaled(placed, ship, 1.0 / pixelsPerMetre, view.frame(), List.of(), width);
    }

    private static Frame atlas(NavMapView view, int x, int y, int width, int height, double zoom, int panX,
            int panY) {
        double reach = 1;
        for (NavMapView.MapNode node : view.children()) {
            reach = Math.max(reach, Math.max(Math.abs(node.at().x()), Math.abs(node.at().z())));
        }
        int cell = (int) Math.max(8, Math.min(width / 3.0, height / 2.0) * zoom);
        double pixelsPerMetre = cell / 2.0 * 0.7 / reach;
        int left = x + (width - 3 * cell) / 2 + panX;
        int top = y + (height - 2 * cell) / 2 + panY;
        List<int[]> cells = new ArrayList<>(6);
        for (int face = 0; face < 6; face++) {
            cells.add(new int[] {left + face % 3 * cell, top + face / 3 * cell, cell});
        }
        List<Placed> placed = new ArrayList<>(view.children().size());
        for (int i = 0; i < view.children().size(); i++) {
            NavMapView.MapNode node = view.children().get(i);
            int[] c = cells.get(node.face().map(Enum::ordinal).orElse(2));
            placed.add(new Placed(i, pixel(c[0] + cell / 2, node.at().x(), pixelsPerMetre),
                    pixel(c[1] + cell / 2, node.at().z(), pixelsPerMetre), 0));
        }
        return scaled(placed, Optional.empty(), 1.0 / pixelsPerMetre, view.frame(), cells, width);
    }

    private static Frame scaled(List<Placed> placed, Optional<int[]> ship, double metresPerPixel,
            NavMapView.Frame frame, List<int[]> cells, int width) {
        // The bar is the largest 1, 2 or 5 times a power of ten that fits a fifth of the area.
        double target = metresPerPixel * width / 5.0;
        double unit = frame == NavMapView.Frame.CELESTIAL ? NavText.METRES_PER_LIGHT_YEAR : 1.0;
        double inUnits = target / unit;
        double power = Math.pow(10, Math.floor(Math.log10(inUnits)));
        double nice = inUnits / power >= 5 ? 5 * power : inUnits / power >= 2 ? 2 * power : power;
        int pixels = (int) Math.max(1, Math.round(nice * unit / metresPerPixel));
        return new Frame(placed, ship, metresPerPixel, pixels, NavText.distance(nice * unit, frame), cells);
    }

    private static int pixel(int centre, double metres, double pixelsPerMetre) {
        double value = centre + metres * pixelsPerMetre;
        return (int) Math.max(-1_000_000, Math.min(1_000_000, Math.round(value)));
    }

    /**
     * How far beyond a body's arrival radius its orbit is still offered. Nearer than this the planner flies rather than
     * warps, and it is inside the rendezvous range of every body that has a surface world.
     */
    private static final double ORBIT_KEY_METRES = 50_000.0;

    private static boolean beside(NavMapView.RouteOption option) {
        return option.fault().map(RouteFault.ALREADY_THERE::equals).orElseGet(() -> option.legs().size() == 1
                && option.legs().get(0).mode() == LegMode.SUBLIGHT
                && option.legs().get(0).distanceMetres() < ORBIT_KEY_METRES);
    }

    /**
     * Whether the map offers the orbit of the body the ship is beside (ADR-0170 A7). There is no route to a place she
     * is at, and a body moves on past its arrival radius within seconds (Luna at up to 1.7 km/s), after which the route
     * is a short flight she cannot win; from either the way on is down. The server decides the entry itself.
     *
     * @param view the view
     * @return whether the selection is a body she is at or near, unless this level shows it with nothing charted under
     *         it
     */
    public static boolean offersOrbitHere(NavMapView view) {
        return view.selection().filter(selected -> selected.place().tier() == DestinationTier.BODY
                && !selected.options().isEmpty() && selected.options().stream().allMatch(NavMapLayout::beside)
                && view.children().stream().noneMatch(node -> !node.browsable()
                        && node.place().key().equals(selected.place().key()))).isPresent();
    }
}
