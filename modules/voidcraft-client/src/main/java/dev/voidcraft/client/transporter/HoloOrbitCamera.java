package dev.voidcraft.client.transporter;

/**
 * The transporter hologram's camera (ADR-0152 Amendment 6, plan section 6.8): orbit, pan and an eased zoom, with the
 * plan's clamps, and a damped follow so a bystander's projection mirrors what the operator does without snapping.
 * Pure state; the screen feeds it input and reads it each frame.
 */
public final class HoloOrbitCamera {

    /** The closest zoom. */
    public static final double MIN_ZOOM = 0.4;
    /** The farthest zoom. */
    public static final double MAX_ZOOM = 12.0;
    /** How far above or below the ship the view may tilt, radians (85 degrees). */
    public static final double PITCH_LIMIT = Math.toRadians(85.0);
    /** How far the view may be panned, in the model's radii. */
    public static final double PAN_LIMIT = 1.5;
    /** The zoom's ease: 95% of a wheel step lands within 0.15 s. */
    public static final double ZOOM_TIME_CONSTANT = 0.05;
    /** One wheel notch. */
    public static final double WHEEL_FACTOR = 1.15;
    /** The view a reset returns to. */
    public static final double DEFAULT_YAW = 0.75;
    /** The tilt a reset returns to. */
    public static final double DEFAULT_PITCH = 0.45;
    /** How quickly a mirror catches the camera it follows, per second. */
    public static final double MIRROR_RATE = 6.0;

    private double yaw = DEFAULT_YAW;
    private double pitch = DEFAULT_PITCH;
    private double zoom = 1.0;
    private double zoomTarget = 1.0;
    private double panX;
    private double panY;

    /**
     * Orbits by a drag.
     *
     * @param yawRadians the turn about the vertical
     * @param pitchRadians the tilt
     */
    public void orbit(double yawRadians, double pitchRadians) {
        if (!Double.isFinite(yawRadians) || !Double.isFinite(pitchRadians)) {
            return;
        }
        yaw = wrap(yaw + yawRadians);
        pitch = clamp(pitch + pitchRadians, -PITCH_LIMIT, PITCH_LIMIT);
    }

    /**
     * Pans in the view plane.
     *
     * @param dx across, in the model's radii
     * @param dy up, in the model's radii
     */
    public void pan(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            return;
        }
        panX = clamp(panX + dx, -PAN_LIMIT, PAN_LIMIT);
        panY = clamp(panY + dy, -PAN_LIMIT, PAN_LIMIT);
    }

    /**
     * Zooms by wheel notches; the zoom eases toward it.
     *
     * @param notches positive to come closer
     */
    public void wheel(double notches) {
        if (!Double.isFinite(notches)) {
            return;
        }
        zoomTarget = clamp(zoomTarget * Math.pow(WHEEL_FACTOR, notches), MIN_ZOOM, MAX_ZOOM);
    }

    /**
     * Centres on a point and zooms to it: a double click on the hull.
     *
     * @param x the point across, in the model's radii from its centre
     * @param y the point up
     * @param zoomTo the zoom to ease to
     */
    public void focus(double x, double y, double zoomTo) {
        panX = clamp(-x, -PAN_LIMIT, PAN_LIMIT);
        panY = clamp(-y, -PAN_LIMIT, PAN_LIMIT);
        zoomTarget = clamp(zoomTo, MIN_ZOOM, MAX_ZOOM);
    }

    /** Back to the whole ship, framed: R, or a double click on empty space. */
    public void reset() {
        yaw = DEFAULT_YAW;
        pitch = DEFAULT_PITCH;
        zoomTarget = 1.0;
        panX = 0.0;
        panY = 0.0;
    }

    /**
     * Moves the eased zoom on.
     *
     * @param seconds since the last frame
     */
    public void advance(double seconds) {
        if (!(seconds > 0.0)) {
            return;
        }
        double kept = Math.exp(-seconds / ZOOM_TIME_CONSTANT);
        zoom = zoomTarget + (zoom - zoomTarget) * kept;
    }

    /**
     * Follows another camera with damping: a bystander's projection following the operator's.
     *
     * @param yawTo the yaw followed
     * @param pitchTo the pitch followed
     * @param zoomTo the zoom followed
     * @param seconds since the last frame
     * @param instant whether to jump there at once (reduced motion)
     */
    public void mirror(double yawTo, double pitchTo, double zoomTo, double seconds, boolean instant) {
        if (!Double.isFinite(yawTo) || !Double.isFinite(pitchTo) || !Double.isFinite(zoomTo)) {
            return;
        }
        double toPitch = clamp(pitchTo, -PITCH_LIMIT, PITCH_LIMIT);
        double toZoom = clamp(zoomTo, MIN_ZOOM, MAX_ZOOM);
        if (instant || !(seconds > 0.0)) {
            yaw = wrap(yawTo);
            pitch = toPitch;
            zoom = toZoom;
            zoomTarget = toZoom;
            return;
        }
        double share = 1.0 - Math.exp(-MIRROR_RATE * seconds);
        yaw = wrap(yaw + wrap(yawTo - yaw) * share);
        pitch += (toPitch - pitch) * share;
        zoom += (toZoom - zoom) * share;
        zoomTarget = zoom;
    }

    /** @return the turn about the vertical, radians, in [-pi, pi) */
    public double yaw() {
        return yaw;
    }

    /** @return the tilt, radians */
    public double pitch() {
        return pitch;
    }

    /** @return the zoom drawn this frame */
    public double zoom() {
        return zoom;
    }

    /** @return the zoom being eased toward */
    public double zoomTarget() {
        return zoomTarget;
    }

    /** @return the pan across, model radii */
    public double panX() {
        return panX;
    }

    /** @return the pan up, model radii */
    public double panY() {
        return panY;
    }

    static double wrap(double angle) {
        double turned = (angle + Math.PI) % (2 * Math.PI);
        if (turned < 0) {
            turned += 2 * Math.PI;
        }
        return turned - Math.PI;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
