package dev.voidcraft.client.schematic;

import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import java.util.Objects;

/**
 * Where the Master Systems Display's camera and overlays are between one mode and the next.
 *
 * <p>Every quantity a mode sets — each overlay's weight, each system's emphasis, the hull's tint,
 * the camera's distance and tilt, the tab underline — chases its target exponentially, so a mode
 * change is a smooth swing and cross-fade of about a third of a second, and a change of mind halfway
 * through simply turns round from wherever the display is. The viewer's own drag and scroll are kept
 * as offsets on top of the mode's camera and eased the same way; choosing a mode clears them, so each
 * mode opens on the view it was designed for.
 *
 * <p>The camera turns by itself in a mode that {@link SystemsDisplayMode#turns() turns}, unless the
 * viewer has touched it in the last few seconds; a mode that does not settles bow-up, the nearest way
 * round. A viewer who asked for reduced motion gets every change at once and no turning at all.
 *
 * <p>Nothing here reads a clock: the screen advances it by the real seconds between frames, so it is
 * tested as exactly as it runs.
 */
public final class DisplayTransition {

    /** How fast every eased quantity closes on its target, per second. */
    public static final double RATE = 9.0;

    /** How fast the hologram turns by itself, radians a second. */
    public static final double TURN_RADIANS_PER_SECOND = 0.16;

    /** How long after a drag or scroll the hologram starts turning by itself again, seconds. */
    public static final double IDLE_SECONDS = 4.0;

    /** The tilt the viewer may add to or take from a mode's, radians. */
    public static final double MAX_PITCH_OFFSET = 0.9;

    /** The nearest and furthest the viewer may zoom, as a multiple of the mode's own distance. */
    public static final double MIN_ZOOM = 0.6;
    public static final double MAX_ZOOM = 3.5;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();
    private static final Overlay[] OVERLAYS = Overlay.values();

    private SystemsDisplayMode mode;
    private final double[] weights = new double[OVERLAYS.length];
    private final double[] emphasis = new double[FAMILIES.length];
    private final double[] tint = new double[3];
    private double fit;
    private double pitch;
    private double yaw;
    private double tab;
    private double pitchOffset;
    private double zoom = 1.0;
    private double shownZoom = 1.0;
    private double sinceTouched = Double.POSITIVE_INFINITY;

    /**
     * @param initial the mode the display opens in; it opens there, not easing toward it
     * @param yaw the hologram's opening turn, radians
     */
    public DisplayTransition(SystemsDisplayMode initial, double yaw) {
        this.mode = Objects.requireNonNull(initial, "initial");
        this.yaw = yaw;
        snap();
    }

    /**
     * Chooses a mode. The display eases toward it from wherever it is; the viewer's own tilt and
     * zoom are cleared.
     *
     * @param next the mode
     */
    public void select(SystemsDisplayMode next) {
        Objects.requireNonNull(next, "next");
        if (next != mode) {
            mode = next;
            pitchOffset = 0.0;
            zoom = 1.0;
        }
    }

    /**
     * The viewer dragged the hologram.
     *
     * @param yawRadians how far to turn it
     * @param pitchRadians how far to tip it; the tilt stays within {@link #MAX_PITCH_OFFSET} of the
     *     mode's own and between level and straight down
     */
    public void drag(double yawRadians, double pitchRadians) {
        yaw += yawRadians;
        double wanted = pitchOffset + pitchRadians;
        double least = Math.max(-MAX_PITCH_OFFSET, 0.05 - mode.pitch());
        double most = Math.min(MAX_PITCH_OFFSET, 1.45 - mode.pitch());
        pitchOffset = Math.max(least, Math.min(most, wanted));
        sinceTouched = 0.0;
    }

    /**
     * The viewer scrolled on the hologram.
     *
     * @param factor how much nearer to draw it: above 1 zooms in
     */
    public void zoom(double factor) {
        if (!(factor > 0.0)) {
            return;
        }
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * factor));
        sinceTouched = 0.0;
    }

    /**
     * Moves every eased quantity on by some real time.
     *
     * @param seconds the time since the last frame; a long stall counts as a quarter of a second
     * @param reducedMotion whether the viewer asked for reduced motion: everything snaps, nothing
     *     turns by itself, and a mode that settles bow-up is put bow-up at once when left idle
     */
    public void advance(double seconds, boolean reducedMotion) {
        double dt = Math.max(0.0, Math.min(0.25, seconds));
        sinceTouched += dt;
        if (reducedMotion) {
            snap();
            if (sinceTouched > IDLE_SECONDS && !mode.turns()) {
                yaw = Math.rint(yaw / (2.0 * Math.PI)) * 2.0 * Math.PI;
            }
            return;
        }
        double k = 1.0 - Math.exp(-RATE * dt);
        for (Overlay overlay : OVERLAYS) {
            weights[overlay.ordinal()] += (mode.weight(overlay) - weights[overlay.ordinal()]) * k;
        }
        for (SchematicPalette.Family family : FAMILIES) {
            emphasis[family.ordinal()] += (mode.emphasis(family) - emphasis[family.ordinal()]) * k;
        }
        int rgb = mode.hullRgb();
        tint[0] += (((rgb >> 16) & 0xFF) - tint[0]) * k;
        tint[1] += (((rgb >> 8) & 0xFF) - tint[1]) * k;
        tint[2] += ((rgb & 0xFF) - tint[2]) * k;
        fit += (mode.fitRadius() - fit) * k;
        pitch += (mode.pitch() + pitchOffset - pitch) * k;
        shownZoom += (zoom - shownZoom) * k;
        tab += (mode.ordinal() - tab) * k;
        boolean idle = sinceTouched > IDLE_SECONDS;
        if (idle && mode.turns()) {
            yaw += dt * TURN_RADIANS_PER_SECOND;
        } else if (idle) {
            double settled = Math.rint(yaw / (2.0 * Math.PI)) * 2.0 * Math.PI;
            yaw += (settled - yaw) * k;
        }
    }

    private void snap() {
        for (Overlay overlay : OVERLAYS) {
            weights[overlay.ordinal()] = mode.weight(overlay);
        }
        for (SchematicPalette.Family family : FAMILIES) {
            emphasis[family.ordinal()] = mode.emphasis(family);
        }
        int rgb = mode.hullRgb();
        tint[0] = (rgb >> 16) & 0xFF;
        tint[1] = (rgb >> 8) & 0xFF;
        tint[2] = rgb & 0xFF;
        fit = mode.fitRadius();
        pitch = mode.pitch() + pitchOffset;
        shownZoom = zoom;
        tab = mode.ordinal();
    }

    /** @return the mode chosen, which the display is at or on its way to */
    public SystemsDisplayMode mode() {
        return mode;
    }

    /**
     * @param overlay an overlay
     * @return how strongly it is drawn this frame
     */
    public double weight(Overlay overlay) {
        return weights[Objects.requireNonNull(overlay, "overlay").ordinal()];
    }

    /**
     * @param family a system
     * @return how strongly its blocks and marks glow this frame
     */
    public double emphasis(SchematicPalette.Family family) {
        return emphasis[Objects.requireNonNull(family, "family").ordinal()];
    }

    /** @return the hull's tint this frame, {@code 0xRRGGBB} */
    public int hullRgb() {
        return ((int) Math.round(tint[0]) << 16) | ((int) Math.round(tint[1]) << 8) | (int) Math.round(tint[2]);
    }

    /** @return how much of the view the bubble's radius fills this frame, zoom included */
    public double fitRadius() {
        return fit / shownZoom;
    }

    /** @return the camera's tilt this frame, radians */
    public double pitch() {
        return pitch;
    }

    /** @return the hologram's turn this frame, radians */
    public double yaw() {
        return yaw;
    }

    /** @return where the tab underline is this frame, in tabs from the first */
    public double tabPosition() {
        return tab;
    }
}
