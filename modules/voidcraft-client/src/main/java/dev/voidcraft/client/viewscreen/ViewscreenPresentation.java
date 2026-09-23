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
}
