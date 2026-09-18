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
 * adapters that own one: {@code ShieldRippleGeometry} in {@code voidcraft-adapter-vs-client} owns
 * the transform and {@code ShieldFieldRenderer} in {@code voidcraft-adapter-fabric-client} owns
 * the buffer, and neither re-decides an intensity or a damping that is decided here.
 *
 * <p>Issue #150 layered the exterior effect — a bright core at the anchor, the expanding band, and a
 * residual glow that outlives it — and every one of those layers is sized and timed here from the
 * same severity table ({@link #coreIntensity}, {@link #coreRadius},
 * {@link #residualGlowIntensity}, {@link #residualGlowTicks}), so there is still exactly one
 * tuning path from a committed severity to what a viewer sees.
 */
public final class ShieldImpactPresentation {

    /** Fraction of its final radius a band starts at, so it visibly expands from the impact. */
    private static final double INITIAL_RADIUS_FRACTION = 0.25;

    /** The impact core's half-size as a fraction of the ripple cap, at full severity. */
    private static final double CORE_RADIUS_FRACTION = 0.35;

    /** How much of the flash intensity the residual glow holds. */
    private static final double RESIDUAL_GLOW_FRACTION = 0.35;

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

    /**
     * How far along its growth from {@link #INITIAL_RADIUS_FRACTION} of its final radius to all
     * of it a band is at a given age, in {@code [0, 1]}.
     *
     * <p>A reduced-motion viewer gets the band at its final size throughout, fading rather than
     * expanding: the ripple is the most motion-heavy thing this feature draws, and holding it
     * still is the same "reduce, do not drop" rule every other channel follows. Decided here, with
     * the other accessibility rules, rather than in the effect store.
     *
     * @param age how far through the band's lifetime, {@code [0, 1]}
     * @param config the viewer's accessibility settings
     * @return the fraction of the final radius to draw at
     */
    public static double rippleGrowth(double age, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (!Double.isFinite(age) || age < 0.0 || age > 1.0) {
            throw new IllegalArgumentException("age must be in [0, 1], got " + age);
        }
        if (config.motionReduced()) {
            return 1.0;
        }
        return INITIAL_RADIUS_FRACTION + (1.0 - INITIAL_RADIUS_FRACTION) * age;
    }

    /**
     * Intensity of the bright impact core at the anchor, in {@code [0, 1]}.
     *
     * <p>The core is the flash of the hit itself, so it rides the flash channel: a reduced-flash
     * viewer gets the same steady mid value {@link #flashIntensity} gives the console border, and a
     * {@code NONE} outcome gets nothing. It is not a second tuning path — the severity table that
     * sizes the band sizes this too.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return the intensity the core layer should start at, before it decays
     */
    public static double coreIntensity(ShieldImpactSeverity severity, AccessibilityConfig config) {
        return flashIntensity(severity, config);
    }

    /**
     * Half-size of the impact core in {@code [0, 1]}, relative to the face's ripple cap.
     *
     * <p>Strictly smaller than {@link #rippleRadius} for every drawable severity, so the core
     * always sits inside the band's final extent rather than being the band.
     *
     * @param severity the committed outcome
     * @return the core radius scalar
     */
    public static double coreRadius(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        return baseIntensity(severity) * CORE_RADIUS_FRACTION;
    }

    /**
     * Intensity of the faint residual glow that lingers over the struck region, in {@code [0, 1]}.
     *
     * <p>A fraction of the flash channel, so it is damped exactly as the flash is: a reduced-flash
     * viewer's glow is a fraction of the steady mid value, never of the full one.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return the intensity the glow layer holds while the band is live and decays from after
     */
    public static double residualGlowIntensity(
            ShieldImpactSeverity severity, AccessibilityConfig config) {
        return flashIntensity(severity, config) * RESIDUAL_GLOW_FRACTION;
    }

    /**
     * How many ticks the residual glow outlives the band by.
     *
     * <p>Scaled by severity from the band's own tuned lifetime, so a heavier hit lingers longer
     * — that is the "severity changes lifetime" half of Issue #150's acceptance criteria — and a
     * {@code NONE} outcome lingers not at all.
     *
     * @param severity the committed outcome
     * @param bandLifetimeTicks the band's tuned lifetime, positive
     * @return the glow tail in ticks, non-negative
     */
    public static int residualGlowTicks(ShieldImpactSeverity severity, int bandLifetimeTicks) {
        Objects.requireNonNull(severity, "severity");
        if (bandLifetimeTicks <= 0) {
            throw new IllegalArgumentException(
                    "band lifetime must be positive, got " + bandLifetimeTicks);
        }
        return (int) Math.round(bandLifetimeTicks * baseIntensity(severity));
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
