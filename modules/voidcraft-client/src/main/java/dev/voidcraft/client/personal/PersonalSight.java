package dev.voidcraft.client.personal;

import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.List;

/**
 * The phaser's optics (ADR-0149 Amendment 2), as arithmetic: the rifle scope's magnifications, the pistol's slight
 * aim zoom, the field of view a magnification gives, how the mouse slows with it, and how a point drawn by the
 * first-person hand pass maps into the world. The client state and the drawing are the adapter's.
 */
public final class PersonalSight {

    /** The rifle scope's steps, cycled by the mouse wheel while scoped. */
    public static final List<Integer> RIFLE_ZOOMS = List.of(2, 4, 8);

    /** The step a fresh client starts on. */
    public static final int DEFAULT_RIFLE_ZOOM = 4;

    /** What aiming a pistol magnifies by. */
    public static final double PISTOL_AIM_ZOOM = 1.25;

    /** How far the holographic sight marks targets, metres: the pistol's and the rifle's. */
    public static final double PISTOL_MARK_RANGE = 64.0;

    /** The rifle's marking range. */
    public static final double RIFLE_MARK_RANGE = 160.0;

    /** The most targets marked at once. */
    public static final int MAX_MARKS = 12;

    private PersonalSight() {
    }

    /**
     * The magnification this frame.
     *
     * @param family pistol or rifle
     * @param aim 0 (hip) to 1 (aimed), smoothed
     * @param scoped 0 to 1: how far the rifle's scope is at the eye
     * @param rifleZoom the selected scope step
     * @return 1 for none
     */
    public static double magnification(PersonalWeaponFamily family, double aim, double scoped, int rifleZoom) {
        if (family == PersonalWeaponFamily.RIFLE) {
            return 1.0 + (Math.max(1, rifleZoom) - 1.0) * clamp01(scoped);
        }
        return 1.0 + (PISTOL_AIM_ZOOM - 1.0) * clamp01(aim);
    }

    /**
     * A field of view narrowed by a magnification, so that what is at the centre appears that many times larger.
     *
     * @param fovDegrees the vertical field of view
     * @param magnification 1 or more
     * @return the narrowed field of view, degrees
     */
    public static double magnifiedFov(double fovDegrees, double magnification) {
        if (!(magnification > 1.0) || !(fovDegrees > 0.0 && fovDegrees < 180.0)) {
            return fovDegrees;
        }
        double half = Math.toRadians(fovDegrees) / 2.0;
        return Math.toDegrees(2.0 * Math.atan(Math.tan(half) / magnification));
    }

    /**
     * How much the mouse turns the view per count while magnified, so a scoped view moves across the screen at the
     * speed an unmagnified one does.
     *
     * @param magnification 1 or more
     * @return the factor, at most 1
     */
    public static double mouseFactor(double magnification) {
        return magnification > 1.0 ? 1.0 / magnification : 1.0;
    }

    /**
     * The next scope step.
     *
     * @param current the step now
     * @param direction positive for more magnification
     * @return the step after it, held at the ends
     */
    public static int nextZoom(int current, int direction) {
        int index = RIFLE_ZOOMS.indexOf(current);
        if (index < 0) {
            return DEFAULT_RIFLE_ZOOM;
        }
        int next = Math.max(0, Math.min(RIFLE_ZOOMS.size() - 1, index + Integer.signum(direction)));
        return RIFLE_ZOOMS.get(next);
    }

    /**
     * The factor that carries a point drawn by the first-person hand pass (always at its own field of view) to the
     * view-space point the world draws on the same pixel at the same depth: right and up are scaled by it, depth is
     * kept.
     *
     * @param worldFovDegrees the world's vertical field of view this frame
     * @param handFovDegrees the hand pass's
     * @return the factor
     */
    public static double handToWorld(double worldFovDegrees, double handFovDegrees) {
        return Math.tan(Math.toRadians(worldFovDegrees) / 2.0) / Math.tan(Math.toRadians(handFovDegrees) / 2.0);
    }

    /**
     * The compass heading of a yaw, degrees clockwise from north.
     *
     * @param yawDegrees the game's yaw (0 faces south, 90 west)
     * @return 0 to 360
     */
    public static double heading(double yawDegrees) {
        double heading = (yawDegrees + 180.0) % 360.0;
        return heading < 0.0 ? heading + 360.0 : heading;
    }

    /**
     * How far a holder may mark targets.
     *
     * @param family pistol or rifle
     * @return metres
     */
    public static double markRange(PersonalWeaponFamily family) {
        return family == PersonalWeaponFamily.RIFLE ? RIFLE_MARK_RANGE : PISTOL_MARK_RANGE;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
