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
 * adapters that own one: {@code ShieldBubbleGeometry} in {@code voidcraft-adapter-vs-client} owns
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
    private static final double RESIDUAL_GLOW_FRACTION = 0.55;

    /** Ticks one full pulse of the sustained-overload flicker takes. */
    private static final int OVERLOAD_FLICKER_PERIOD_TICKS = 7;

    /** Never-zero floor the overload flicker breathes above, so it always draws something. */
    private static final double OVERLOAD_FLICKER_FLOOR = 0.25;

    /** How far toward grey the overload presentation desaturates at the peak of its flicker. */
    private static final double OVERLOAD_MAX_DESATURATION = 0.6;

    /** Fixed radius fraction the sustained-overload patch holds at; it flickers, it does not grow. */
    private static final double OVERLOAD_RADIUS_FRACTION = 0.85;

    /** Ticks one full breath of the held-collapse dark patch takes; slow, unlike the flicker. */
    private static final int COLLAPSE_HOLD_PERIOD_TICKS = 50;

    /** Never-zero floor the held-collapse patch breathes above. */
    private static final double COLLAPSE_HOLD_FLOOR = 0.10;

    /** Ceiling the held-collapse patch breathes up to. */
    private static final double COLLAPSE_HOLD_CEILING = 0.30;

    /** Radius fraction the held-collapse patch shrinks to once the field has gone dark. */
    private static final double COLLAPSE_HOLD_RADIUS_FRACTION = 0.35;

    /** Peak intensity a recovery fade-in reaches once complete. */
    private static final double RECOVERY_PEAK_INTENSITY = 0.7;

    /** Recovery's base audio volume before the viewer's own setting, in {@code [0, 1]}. */
    private static final double RECOVERY_BASE_VOLUME = 0.5;

    /** Intensity a recovery fade-in starts at, so its very first frame still draws something. */
    private static final double RECOVERY_START_FLOOR = 0.05;

    /** Fixed radius fraction the recovery patch holds at; it fades in, it does not grow. */
    private static final double RECOVERY_RADIUS_FRACTION = 0.6;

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
        return config.scaleVolume(baseIntensity(severity));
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
     * How much of the struck section's brightness it gives up over the band's lifetime, before the
     * glow tail takes it the rest of the way: the section flares with the hit and eases as the
     * wavefront crosses it, rather than holding flat and then fading.
     */
    public static final double SHELL_EASE = 0.35;

    /**
     * How far the expanding band reaches, as a fraction of the face's ripple cap.
     *
     * <p>Every drawable severity reaches a visible distance — a light hit is still a ring you can
     * see crossing the field, not a pinprick — and a heavier one reaches further, so radius still
     * reads severity alongside colour. {@code NONE} reaches nowhere.
     *
     * @param severity the committed outcome
     * @return the reach, in {@code [0, 1]}
     */
    public static double bandReach(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        double base = baseIntensity(severity);
        return base <= 0.0 ? 0.0 : 0.45 + 0.55 * base;
    }

    /**
     * How much of the face the struck section of field lights up, as a fraction of the ripple cap.
     *
     * <p>Wider than the band, so the band crosses a lit section of lattice as it spreads — the
     * section of shield the reference art draws around a hit — and still one face's patch.
     *
     * @param severity the committed outcome
     * @return the reach, in {@code [0, 1]}
     */
    public static double shellReach(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        double base = baseIntensity(severity);
        return base <= 0.0 ? 0.0 : 0.6 + 0.4 * base;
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
     * <p>Strictly smaller than {@link #bandReach} for every drawable severity, so the core always
     * sits inside the band's final extent rather than being the band.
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

    /**
     * A stable, namespaced text status key for a recovery, matching {@link #statusKey}'s scheme
     * for a severity.
     *
     * @return a namespaced identifier a presentation layer can localize
     */
    public static String recoveryStatusKey() {
        return "voidcraft:shields.impact.recovery";
    }

    /**
     * Recovery's audio volume, scaled by the viewer's configured volume, the same one path every
     * shield cue's volume goes through.
     *
     * @param config the viewer's accessibility settings
     * @return the volume a recovery audio cue should play at
     */
    public static double recoveryAudioVolume(AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        return config.scaleVolume(RECOVERY_BASE_VOLUME);
    }

    /**
     * The sustained-overload patch's radius, in {@code [0, 1]} relative to the ripple cap.
     *
     * <p>Fixed rather than derived from a severity table: Issue #151's overload presentation is a
     * standing condition, not a hit, so nothing about it grows the way a band does.
     *
     * @return the radius scalar
     */
    public static double overloadRadius() {
        return OVERLOAD_RADIUS_FRACTION;
    }

    /**
     * The sustained-overload patch's flicker intensity at a point in its life, in {@code [0, 1]}.
     *
     * <p>Driven purely by elapsed ticks since the server's committed {@code OVERLOAD_ENGAGED}
     * transition — never by how many hits landed — which is the whole point of keeping this
     * separate from {@link #baseIntensity}'s per-hit table. A reduced-motion or reduced-flash
     * viewer gets a steady mid value instead of a pulse: the same "dampen, do not drop" rule
     * {@link #flashIntensity} already applies.
     *
     * @param ticksSinceEngaged ticks since the region entered sustained load, non-negative
     * @param config the viewer's accessibility settings
     * @return the intensity the flicker should draw at
     */
    public static double overloadFlickerIntensity(long ticksSinceEngaged, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        requireNonNegative(ticksSinceEngaged, "ticks since engaged");
        if (config.motionReduced() || config.flashReduced()) {
            return 0.5;
        }
        double wave = wave(ticksSinceEngaged, OVERLOAD_FLICKER_PERIOD_TICKS, 0.0);
        return OVERLOAD_FLICKER_FLOOR
                + (baseIntensity(ShieldImpactSeverity.OVERLOAD) - OVERLOAD_FLICKER_FLOOR) * wave;
    }

    /**
     * How far the sustained-overload patch's colour has desaturated toward grey, in {@code [0, 1]}.
     *
     * <p>Out of phase with {@link #overloadFlickerIntensity} rather than locked to it, so the
     * patch reads as an unsteady field rather than a single value driving two channels at once. A
     * reduced-motion viewer holds at half the peak instead of oscillating.
     *
     * @param ticksSinceEngaged ticks since the region entered sustained load, non-negative
     * @param config the viewer's accessibility settings
     * @return the desaturation fraction
     */
    public static double overloadDesaturation(long ticksSinceEngaged, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        requireNonNegative(ticksSinceEngaged, "ticks since engaged");
        if (config.motionReduced()) {
            return OVERLOAD_MAX_DESATURATION * 0.5;
        }
        double wave = wave(
                ticksSinceEngaged, OVERLOAD_FLICKER_PERIOD_TICKS, OVERLOAD_FLICKER_PERIOD_TICKS / 2.0);
        return OVERLOAD_MAX_DESATURATION * wave;
    }

    /**
     * The held-collapse patch's radius once the field has gone dark, in {@code [0, 1]}.
     *
     * @return the radius scalar
     */
    public static double collapseHoldRadius() {
        return COLLAPSE_HOLD_RADIUS_FRACTION;
    }

    /**
     * The held-collapse patch's intensity at a point in its life, in {@code [0, 1]}.
     *
     * <p>This is the "stays visibly down" half of Issue #151's collapse presentation: once the
     * initial hard flash and its glow tail finish, the region does not vanish — it holds a small,
     * slowly breathing dark-red patch for as long as the simulation reports it collapsed. A
     * reduced-motion or reduced-flash viewer gets the breathing pattern's steady midpoint instead.
     *
     * @param ticksSinceHeld ticks since the flash phase ended and the field went dark, non-negative
     * @param config the viewer's accessibility settings
     * @return the intensity the held patch should draw at
     */
    public static double collapseHoldIntensity(long ticksSinceHeld, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        requireNonNegative(ticksSinceHeld, "ticks since held");
        if (config.motionReduced() || config.flashReduced()) {
            return (COLLAPSE_HOLD_FLOOR + COLLAPSE_HOLD_CEILING) / 2.0;
        }
        double wave = wave(ticksSinceHeld, COLLAPSE_HOLD_PERIOD_TICKS, 0.0);
        return COLLAPSE_HOLD_FLOOR + (COLLAPSE_HOLD_CEILING - COLLAPSE_HOLD_FLOOR) * wave;
    }

    /**
     * The recovery patch's radius, in {@code [0, 1]}.
     *
     * @return the radius scalar
     */
    public static double recoveryRadius() {
        return RECOVERY_RADIUS_FRACTION;
    }

    /**
     * The recovery patch's fade-in intensity at a point in its life, in {@code [0, 1]}.
     *
     * <p>A reduced-flash viewer gets the steady midpoint of the fade rather than watching it climb,
     * and a reduced-motion viewer gets the fade's final, fully-restored intensity from the first
     * frame — both the same "reduce the animation, keep the signal" rule
     * {@link #rippleGrowth} already applies to the absorption band.
     *
     * @param age how far through the recovery animation the effect is, {@code [0, 1]}
     * @param config the viewer's accessibility settings
     * @return the intensity the fade-in should draw at
     */
    public static double recoveryFadeIntensity(double age, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (!Double.isFinite(age) || age < 0.0 || age > 1.0) {
            throw new IllegalArgumentException("age must be in [0, 1], got " + age);
        }
        if (config.flashReduced()) {
            return RECOVERY_PEAK_INTENSITY * 0.5;
        }
        if (config.motionReduced()) {
            return RECOVERY_PEAK_INTENSITY;
        }
        return RECOVERY_START_FLOOR + (RECOVERY_PEAK_INTENSITY - RECOVERY_START_FLOOR) * age;
    }

    /** A deterministic {@code [0, 1]} oscillation, one full cycle every {@code periodTicks}. */
    private static double wave(long ticks, int periodTicks, double phaseOffsetTicks) {
        double t = (ticks + phaseOffsetTicks) % periodTicks;
        return 0.5 + 0.5 * Math.sin(2.0 * Math.PI * t / periodTicks);
    }

    private static void requireNonNegative(long ticks, String name) {
        if (ticks < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + ticks);
        }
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

    // ------------------------------------------------------------------ the bubble (ADR-0060 D10)

    /** Ticks an impact's ring takes to spread from the hit to its reach. */
    public static final int BUBBLE_SPREAD_TICKS = 12;

    /** Ticks an impact lights the bubble for, spread and fade together. */
    public static final int BUBBLE_IMPACT_TICKS = 26;

    /** Ticks a collapse flickers the whole bubble before it has gone. */
    public static final int BUBBLE_COLLAPSE_TICKS = 60;

    /** Ticks a recovery takes to re-form the bubble outward from the face that fell, and fade. */
    public static final int BUBBLE_RECOVERY_TICKS = 34;

    /** A strained face's glow on the bubble, as a share of its patch's own pulsing intensity. */
    public static final double STRAIN_BUBBLE_SHARE = 0.45;

    /**
     * The collapse flicker, as alternating on and off ticks: steady at first, sputtering out, every
     * beat at least two ticks so it reads as flickering at any frame rate a client runs at. The last
     * stretch past the pattern is the bubble fading from its last flash.
     */
    private static final int[] COLLAPSE_FLICKER = {5, 3, 4, 3, 5, 4, 3, 5, 2, 6, 2, 8};

    /** How much of the bubble stays lit between flickers: it flickers in and out, not on and off. */
    private static final double COLLAPSE_FLICKER_FLOOR = 0.12;

    /**
     * How far round the bubble an impact of a severity spreads before it dies, as a fraction of the
     * way round: a glancing hit lights a patch, a heavy one a good part of that side, and only a
     * collapse lights the whole shell. Never 1 for an absorbed hit.
     *
     * @param severity the committed severity
     * @return the reach, {@code (0, 1)}
     */
    public static double bubbleReach(ShieldImpactSeverity severity) {
        Objects.requireNonNull(severity, "severity");
        return switch (severity) {
            case NONE -> 0.10;
            case WEAK -> 0.15;
            case HEAVY -> 0.27;
            case OVERLOAD -> 0.40;
            case COLLAPSE -> 0.55;
        };
    }

    /**
     * How bright an impact lights the field around it at its start, by severity: kept low, so the
     * bubble reads as a thin energy field rather than a glowing dome.
     *
     * @param severity the committed severity
     * @param config the viewer's accessibility settings
     * @return the peak brightness, {@code [0, 1]}
     */
    public static double bubblePeak(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        double peak = switch (severity) {
            case NONE -> 0.35;
            case WEAK -> 0.55;
            case HEAVY -> 0.8;
            case OVERLOAD, COLLAPSE -> 1.0;
        };
        return config.flashReduced() ? peak * 0.6 : peak;
    }

    /**
     * How bright the bubble burns right at the point of impact, by severity: well above the field
     * around it, so the hit itself is unmistakable while the rest of the shell stays thin.
     *
     * @param severity the committed severity
     * @param config the viewer's accessibility settings
     * @return the peak brightness, {@code [0, 1]}
     */
    public static double bubbleHotSpot(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        double peak = switch (severity) {
            case NONE -> 0.5;
            case WEAK -> 0.75;
            case HEAVY -> 0.95;
            case OVERLOAD, COLLAPSE -> 1.0;
        };
        return config.flashReduced() ? peak * 0.6 : peak;
    }

    /**
     * How far an impact's ring has travelled, as a share of its reach: fast out of the hit and
     * slowing as it spreads, like a wave losing energy.
     *
     * @param ticks ticks since the hit, with the partial tick
     * @return {@code [0, 1]}
     */
    public static double bubbleSpread(double ticks) {
        double t = Math.max(0.0, Math.min(1.0, ticks / BUBBLE_SPREAD_TICKS));
        return 1.0 - (1.0 - t) * (1.0 - t);
    }

    /**
     * An impact's brightness on the bubble as it fades.
     *
     * @param ticks ticks since the hit
     * @return {@code [0, 1]} of its peak
     */
    public static double bubbleImpactFade(double ticks) {
        double t = Math.max(0.0, Math.min(1.0, ticks / BUBBLE_IMPACT_TICKS));
        return Math.pow(1.0 - t, 1.3);
    }

    /**
     * The whole bubble's brightness through a collapse: flashing in and out on a fixed, deterministic
     * pattern that sputters out, then fading. Reduced flash replaces the flicker with one steady fade.
     *
     * @param ticks ticks since the face collapsed, with the partial tick
     * @param config the viewer's accessibility settings
     * @return {@code [0, 1]}
     */
    public static double collapseFlicker(double ticks, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (ticks < 0.0 || ticks >= BUBBLE_COLLAPSE_TICKS) {
            return 0.0;
        }
        double decay = 1.0 - ticks / BUBBLE_COLLAPSE_TICKS;
        if (config.flashReduced()) {
            return 0.6 * decay;
        }
        double elapsed = 0.0;
        boolean on = true;
        for (int span : COLLAPSE_FLICKER) {
            if (ticks < elapsed + span) {
                return on ? decay : COLLAPSE_FLICKER_FLOOR * decay;
            }
            elapsed += span;
            on = !on;
        }
        return 0.5 * decay;
    }

    /**
     * How far a recovery has re-formed the bubble outward from the face that came back.
     *
     * @param ticks ticks since the recovery
     * @return {@code [0, 1]} of the way round
     */
    public static double recoverySpread(double ticks) {
        double t = Math.max(0.0, Math.min(1.0, ticks / (BUBBLE_RECOVERY_TICKS * 0.6)));
        return 1.0 - (1.0 - t) * (1.0 - t);
    }

    /**
     * The re-forming bubble's brightness: up as it spreads, then away.
     *
     * @param ticks ticks since the recovery
     * @param config the viewer's accessibility settings
     * @return {@code [0, 1]}
     */
    public static double recoveryBubbleFade(double ticks, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (ticks < 0.0 || ticks >= BUBBLE_RECOVERY_TICKS) {
            return 0.0;
        }
        double level = Math.sin(Math.PI * ticks / BUBBLE_RECOVERY_TICKS);
        return config.flashReduced() ? 0.45 * level : 0.7 * level;
    }
}
