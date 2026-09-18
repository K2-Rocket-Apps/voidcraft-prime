package dev.voidcraft.model.propulsion;

import java.util.Objects;

/**
 * Fixed per-{@link ActuatorClass} presentation constants for one exhaust plume: how wide its core
 * and glow are, how long it grows at full burn, what colour each layer is, and how far out a ship's
 * plumes collapse into a handful of glows.
 *
 * <p>The propulsion twin of {@code WeaponTracerStyle}, and it lives in the model for the same
 * reason: the store that times a plume, the geometry that shapes one, and the renderer that draws
 * one all read a single table instead of each carrying its own magic numbers. Nothing here decides
 * whether an actuator fired or how hard — that arrives already committed from the server as an
 * {@link ActuatorPlumeSample} — and this record only says how to show it.
 *
 * <p><b>What bounds the work.</b> The per-frame cost is a function of the caps below and of
 * nothing else — not of a ship's block count, not of how many thrusters a capital ship carries,
 * not of the tick rate. {@link #MAX_PLUMES_PER_SHIP} bounds what one hull may contribute, the
 * server picking its highest-magnitude actuators when a ship has more; {@link #MAX_PLUMES_TOTAL}
 * bounds what every visible hull may contribute together; and {@link #MAX_QUADS_PER_FRAME} is
 * derived from both rather than tuned beside them, so the numbers cannot drift apart. Past
 * {@link #lodAggregateMetres()} a ship's plumes collapse to at most
 * {@link #AGGREGATE_GLOWS_PER_SHIP} glows, and past {@link #MAX_DRAW_METRES} — the radius inside
 * which a server tells a client about a ship's plumes at all — nothing is drawn.
 *
 * @param actuatorClass which family this style is for
 * @param coreHalfWidthMetres half the width of the hot inner plume at the nozzle, in metres
 * @param glowHalfWidthMetres half the width of the coloured outer plume at the nozzle, in metres;
 *     wider than the core, which is what makes the core read as sitting inside a glow
 * @param tipWidthFraction how much of the nozzle width survives at the plume's tip, in
 *     {@code (0, 1]}; below one the plume tapers away from the hull instead of ending as a slab
 * @param minLengthMetres the plume's length at the visibility floor, in metres
 * @param maxLengthMetres the plume's length at full rated thrust, in metres
 * @param coreColorArgb packed ARGB for the core; blue-white, because an engine core reads as hot
 * @param glowColorArgb packed ARGB for a healthy actuator's falloff
 * @param impairedGlowColorArgb packed ARGB for the falloff of an actuator held below its rating by
 *     damage or power starvation; different from {@link #glowColorArgb()} on purpose, because that
 *     difference is the acceptance criterion a degraded actuator has to satisfy
 * @param coreAlphaScale the core's share of the plume's intensity, in {@code (0, 1]}
 * @param glowAlphaScale the glow's share, in {@code (0, 1]}; below the core's, so the glow stays
 *     the dimmer layer at every intensity
 * @param lodAggregateMetres the range at or past which this ship's plumes collapse to aggregate
 *     glows
 */
public record ThrusterPlumeStyle(
        ActuatorClass actuatorClass,
        double coreHalfWidthMetres,
        double glowHalfWidthMetres,
        double tipWidthFraction,
        double minLengthMetres,
        double maxLengthMetres,
        int coreColorArgb,
        int glowColorArgb,
        int impairedGlowColorArgb,
        double coreAlphaScale,
        double glowAlphaScale,
        double lodAggregateMetres) {

    /**
     * The most plumes one ship may ever contribute.
     *
     * <p>A capital ship can carry far more actuators than this, which is exactly why the cap
     * exists: the server selects the highest-magnitude actuators and sends only those, so the
     * hardest-burning engines are the ones drawn and the cost of a hull is fixed whatever its
     * thruster count.
     */
    public static final int MAX_PLUMES_PER_SHIP = 16;

    /** The most plumes every visible ship may contribute together on one client. */
    public static final int MAX_PLUMES_TOTAL = 96;

    /** The most glows one ship collapses to past {@link #lodAggregateMetres()}. */
    public static final int AGGREGATE_GLOWS_PER_SHIP = 3;

    /** Quads one plume contributes at {@link ThrusterPlumeDetail#FULL}: glow, core, nozzle. */
    public static final int QUADS_PER_PLUME = 3;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_PLUMES_TOTAL * QUADS_PER_PLUME;

    /**
     * The furthest a plume may be drawn, in metres. It is the broadcast interest radius: past it a
     * server never told this client about the ship's plumes, so drawing one would be inventing a
     * burn. The transport module owns the authoritative constant and a test there pins the two
     * together, because the model may not name a transport module.
     */
    public static final double MAX_DRAW_METRES = 192.0;

    public ThrusterPlumeStyle {
        Objects.requireNonNull(actuatorClass, "actuatorClass");
        requirePositive(coreHalfWidthMetres, "coreHalfWidthMetres");
        requirePositive(glowHalfWidthMetres, "glowHalfWidthMetres");
        if (coreHalfWidthMetres >= glowHalfWidthMetres) {
            throw new IllegalArgumentException(
                    "the core must be narrower than the glow it sits inside, got "
                            + coreHalfWidthMetres + " and " + glowHalfWidthMetres);
        }
        requireUnitFraction(tipWidthFraction, "tipWidthFraction");
        requirePositive(minLengthMetres, "minLengthMetres");
        requirePositive(maxLengthMetres, "maxLengthMetres");
        if (minLengthMetres >= maxLengthMetres) {
            throw new IllegalArgumentException(
                    "a plume must grow with thrust, got min " + minLengthMetres + " and max "
                            + maxLengthMetres);
        }
        requireUnitFraction(coreAlphaScale, "coreAlphaScale");
        requireUnitFraction(glowAlphaScale, "glowAlphaScale");
        if (glowAlphaScale >= coreAlphaScale) {
            throw new IllegalArgumentException(
                    "the glow must be dimmer than the core, got " + glowAlphaScale + " against "
                            + coreAlphaScale);
        }
        requirePositive(lodAggregateMetres, "lodAggregateMetres");
        if (lodAggregateMetres >= MAX_DRAW_METRES) {
            throw new IllegalArgumentException(
                    "lodAggregateMetres must stay inside the interest radius, got "
                            + lodAggregateMetres);
        }
    }

    /**
     * How long a plume is at a given intensity.
     *
     * @param intensity the authoritative magnitude, faded; clamped into {@code [0, 1]}, and a
     *     non-finite value is treated as nothing rather than as an unbounded plume
     * @return the plume's length in metres, between {@link #minLengthMetres()} and
     *     {@link #maxLengthMetres()}
     */
    public double lengthFor(double intensity) {
        double clamped = Double.isFinite(intensity) ? Math.max(0.0, Math.min(1.0, intensity)) : 0.0;
        return minLengthMetres + (maxLengthMetres - minLengthMetres) * clamped;
    }

    /**
     * The falloff colour for one plume, which is where a degraded actuator becomes visible.
     *
     * @param impaired the authoritative impaired flag off the wire
     * @return the impaired colour when the server said so, the healthy one otherwise
     */
    public int glowColorArgb(boolean impaired) {
        return impaired ? impairedGlowColorArgb : glowColorArgb;
    }

    /**
     * The style for one actuator family.
     *
     * @param actuatorClass the family
     * @return that family's style
     */
    public static ThrusterPlumeStyle forClass(ActuatorClass actuatorClass) {
        Objects.requireNonNull(actuatorClass, "actuatorClass");
        return switch (actuatorClass) {
            case MANEUVERING_THRUSTER -> maneuveringDefaults();
            case MAIN_ENGINE -> mainEngineDefaults();
        };
    }

    /**
     * The style for an actuator-class ordinal straight off the wire.
     *
     * <p>An ordinal a newer server minted and this client has never heard of falls back to the
     * thruster style rather than throwing: the packet decoder already drops unknown classes, so
     * this is the second of two guards, and a plume drawn slightly small beats a render thread
     * that threw.
     *
     * @param ordinal the wire ordinal
     * @return that ordinal's style, or the thruster style if this build does not know the ordinal
     */
    public static ThrusterPlumeStyle forOrdinal(int ordinal) {
        ActuatorClass[] values = ActuatorClass.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return maneuveringDefaults();
        }
        return forClass(values[ordinal]);
    }

    /**
     * A maneuvering thruster: a short, narrow blue-white jet that is gone almost as soon as the
     * correction it made.
     *
     * @return the thruster style
     */
    public static ThrusterPlumeStyle maneuveringDefaults() {
        return new ThrusterPlumeStyle(
                ActuatorClass.MANEUVERING_THRUSTER, 0.06, 0.16, 0.35, 0.4, 1.6,
                0xFFF2FAFF, 0xFF8ECBFF, 0xFFFF9A3C, 1.0, 0.45, 48.0);
    }

    /**
     * A main engine: every dimension several times the thruster's, so a ship under power and a
     * ship trimming its attitude are unmistakable from the same distance.
     *
     * @return the main engine style
     */
    public static ThrusterPlumeStyle mainEngineDefaults() {
        return new ThrusterPlumeStyle(
                ActuatorClass.MAIN_ENGINE, 0.22, 0.60, 0.30, 1.2, 6.0,
                0xFFFFFFFF, 0xFF6FB8FF, 0xFFFF8A2B, 1.0, 0.50, 96.0);
    }

    private static void requirePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }

    private static void requireUnitFraction(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0 || value > 1.0) {
            throw new IllegalArgumentException(name + " must be in (0, 1], got " + value);
        }
    }
}
