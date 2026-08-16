package dev.voidcraft.client.bridge;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import java.util.Locale;
import java.util.Objects;

/**
 * Derives client-side presentation parameters for one committed Issue #22 shield impact from its
 * authoritative severity and the viewer's {@link AccessibilityConfig}.
 *
 * <p>Pure and engine-agnostic: it names no Minecraft or Valkyrien Skies type, so it is testable
 * without a client, matching {@link AccessibilityConfig} itself. A real renderer/audio system
 * consumes these bounded scalars; this class only decides intensity and how accessibility
 * settings damp an effect, never whether the effect happened — that is
 * {@link ShieldImpactSeverity} alone, derived upstream from committed simulation state. Both the
 * exterior field parameters ({@link #rippleRadius}, {@link #rendersCollapse}) and the bridge/
 * interior parameters ({@link #shakeMagnitude}, {@link #flashIntensity}, {@link #audioVolume},
 * {@link #statusKey}) live here so one severity value drives both, matching the issue's
 * requirement that exterior and interior feedback show the same authoritative outcome. Which
 * engine hook actually renders a ripple mesh, a console flash, or an alarm sample is left to the
 * adapter that owns a real renderer; {@code voidcraft-adapter-vs-client} is still unpopulated, so
 * a rendered exterior effect remains a documented absence, the same posture Issue #19's external
 * view took for its own rendered-camera boundary.
 */
public final class ShieldImpactPresentation {

    private ShieldImpactPresentation() {
    }

    /**
     * Screen-shake magnitude in {@code [0, 1]}, zero when the viewer has reduced motion or shake.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return the magnitude a camera-shake effect should scale by
     */
    public static double shakeMagnitude(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        if (config.motionReduced() || config.shakeReduced()) {
            return 0.0;
        }
        return baseIntensity(severity);
    }

    /**
     * Flash intensity in {@code [0, 1]}. A reduced-flash viewer receives a steady mid intensity
     * rather than zero whenever the severity carries any signal, so the alert is dampened, not
     * silently dropped, matching {@link AccessibilityConfig#flashReduced()}'s console-border rule.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return the intensity a flash/pulse effect should scale by
     */
    public static double flashIntensity(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        double base = baseIntensity(severity);
        if (config.flashReduced() && base > 0.0) {
            return 0.5;
        }
        return base;
    }

    /**
     * Alarm audio volume in {@code [0, 1]}, scaled by the viewer's configured volume.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return the volume an impact audio cue should play at
     */
    public static double audioVolume(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        return baseIntensity(severity) * config.volumeScale();
    }

    /**
     * A stable, namespaced text status key, always present regardless of accessibility settings,
     * matching {@link AccessibilityConfig#textAlternatives()}'s "never color alone" rule.
     *
     * @param severity the committed outcome
     * @return a namespaced identifier a presentation layer can localize
     */
    public static String statusKey(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        return "voidcraft:shields.impact." + severity.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Exterior field ripple radius in {@code [0, 1]}, relative to a renderer's own field size.
     *
     * @param severity the committed outcome
     * @return the radius scalar
     */
    public static double rippleRadius(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        return baseIntensity(severity);
    }

    /**
     * Whether the region's exterior field should render a collapse-specific effect rather than an
     * ordinary ripple.
     *
     * @param severity the committed outcome
     * @return true only for {@link ShieldImpactSeverity#COLLAPSE}
     */
    public static boolean rendersCollapse(ShieldImpactSeverity severity) {
        return severity == ShieldImpactSeverity.COLLAPSE;
    }

    private static double baseIntensity(ShieldImpactSeverity severity) {
        return switch (severity) {
            case NONE -> 0.0;
            case WEAK -> 0.3;
            case HEAVY -> 0.6;
            case OVERLOAD -> 0.85;
            case COLLAPSE -> 1.0;
        };
    }
}
