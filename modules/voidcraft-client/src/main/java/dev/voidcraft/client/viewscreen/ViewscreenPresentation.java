package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Objects;

/** Small, engine-free presentation policy shared by panel and full-screen views. */
public final class ViewscreenPresentation {

    private ViewscreenPresentation() {
    }

    /**
     * @param signal authoritative server state
     * @return translation key which is always drawn alongside the colour treatment
     */
    public static String textKey(ViewscreenSignalState signal) {
        Objects.requireNonNull(signal, "signal");
        return "voidcraft.viewscreen.status." + signal.name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * @param signal authoritative server state
     * @return opaque status colour for a no-image panel
     */
    public static int statusArgb(ViewscreenSignalState signal) {
        Objects.requireNonNull(signal, "signal");
        return switch (signal) {
            case NO_SIGNAL -> 0xFF2A3038;
            case UNPOWERED -> 0xFF5A4818;
            case DEGRADED -> 0xFF5A3618;
            case LIVE -> 0xFF07131D;
        };
    }

    /**
     * Motion reduction turns a degraded feed into a steady status/noise treatment, never a
     * flickering stale image. The rule is shared so the tile and the full-screen view agree.
     */
    public static boolean useStaticTreatment(
            ViewscreenSignalState signal, AccessibilityConfig accessibility) {
        Objects.requireNonNull(signal, "signal");
        Objects.requireNonNull(accessibility, "accessibility");
        return signal != ViewscreenSignalState.LIVE
                && (signal != ViewscreenSignalState.DEGRADED || accessibility.motionReduced());
    }

    /**
     * The instrument line under a live picture: where the camera is and which way it looks.
     *
     * <p>The picture's own pose, not the camera's placed-block cell. That cell is a Valkyrien Skies
     * shipyard position — millions of blocks from anywhere a player has been — and printing it told
     * nobody anything; the pose is where the image was actually taken from.
     *
     * @param pose the pose the current image was rendered from
     * @return the world position, rounded to the block, and the compass heading of the optical axis
     */
    public static String instrumentLine(ViewscreenPose pose) {
        Objects.requireNonNull(pose, "pose");
        return String.format(java.util.Locale.ROOT, "X %d  Y %d  Z %d  HDG %03d",
                (long) Math.floor(pose.eye().x()), (long) Math.floor(pose.eye().y()),
                (long) Math.floor(pose.eye().z()), heading(pose));
    }

    /**
     * The compass heading of a camera's optical axis: {@code 0} north ({@code -Z}), {@code 90} east.
     *
     * @param pose the camera's pose
     * @return whole degrees, {@code 0..359}
     */
    public static int heading(ViewscreenPose pose) {
        Objects.requireNonNull(pose, "pose");
        double degrees = Math.toDegrees(Math.atan2(pose.forward().x(), -pose.forward().z()));
        int rounded = (int) Math.round(degrees);
        return Math.floorMod(rounded, 360);
    }
}
