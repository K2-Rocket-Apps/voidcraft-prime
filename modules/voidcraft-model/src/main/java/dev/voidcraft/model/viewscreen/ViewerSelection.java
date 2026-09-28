package dev.voidcraft.model.viewscreen;

import java.util.Objects;
import java.util.Optional;

/**
 * What the officers have asked the ship's main viewer to show: the view, whether it tracks the
 * designated contact, and how far it is zoomed (ADR-0078 D3). The server holds one per ship.
 *
 * <p>An empty {@link #view} is the ship's <em>default</em> view, not a view of its own: which camera
 * that is depends on the cameras the ship carries, so it is decided where the cameras are known
 * ({@code ViewscreenCameraResolver}), every time, rather than frozen here. {@link ViewerRequest#RESET}
 * returns to it.
 *
 * @param view the view asked for, empty for the ship's default view
 * @param track whether the view keeps the designated contact centred
 * @param zoom the magnification, a power of two from {@link #MIN_ZOOM} to {@link #MAX_ZOOM}
 */
public record ViewerSelection(Optional<ViewerView> view, boolean track, int zoom) {

    /** No magnification. */
    public static final int MIN_ZOOM = 1;

    /** The narrowest the viewer zooms: the same 8× the full-screen view and Tactical's View offer. */
    public static final int MAX_ZOOM = 8;

    /** The ship's default view, not tracking, at 1×: what a ship nobody has touched shows. */
    public static final ViewerSelection DEFAULT = new ViewerSelection(Optional.empty(), false, MIN_ZOOM);

    public ViewerSelection {
        Objects.requireNonNull(view, "view");
        if (zoom < MIN_ZOOM || zoom > MAX_ZOOM || Integer.bitCount(zoom) != 1) {
            throw new IllegalArgumentException("zoom must be 1, 2, 4 or 8, got " + zoom);
        }
    }

    /**
     * This selection with one request applied: a show request changes the view and keeps the zoom and
     * tracking, a zoom request steps once and stops at either end, and {@link ViewerRequest#RESET}
     * goes back to {@link #DEFAULT}.
     *
     * @param request the press
     * @return the new selection
     */
    public ViewerSelection apply(ViewerRequest request) {
        Objects.requireNonNull(request, "request");
        return switch (request) {
            case SHOW_FWD, SHOW_AFT, SHOW_PORT, SHOW_STBD, SHOW_UP, SHOW_DOWN, SHOW_CHASE ->
                    new ViewerSelection(request.view(), track, zoom);
            case TRACK_ON -> new ViewerSelection(view, true, zoom);
            case TRACK_OFF -> new ViewerSelection(view, false, zoom);
            case ZOOM_IN -> new ViewerSelection(view, track, Math.min(MAX_ZOOM, zoom * 2));
            case ZOOM_OUT -> new ViewerSelection(view, track, Math.max(MIN_ZOOM, zoom / 2));
            case RESET -> DEFAULT;
        };
    }

    /**
     * The view the screens show: the one asked for, or the ship's default.
     *
     * @param defaultView the ship's default view
     * @return the view
     */
    public ViewerView effectiveView(ViewerView defaultView) {
        Objects.requireNonNull(defaultView, "defaultView");
        return view.orElse(defaultView);
    }

    /**
     * The zoom as a power of two, for the two bits the status words carry.
     *
     * @return 0 for 1×, 1 for 2×, 2 for 4×, 3 for 8×
     */
    public int zoomExponent() {
        return Integer.numberOfTrailingZeros(zoom);
    }

    /**
     * The zoom a two-bit exponent stands for.
     *
     * @param exponent 0 to 3; anything else is clamped
     * @return 1, 2, 4 or 8
     */
    public static int zoomOfExponent(int exponent) {
        return 1 << Math.max(0, Math.min(3, exponent));
    }
}
