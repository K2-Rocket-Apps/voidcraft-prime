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
     * The most plumes one ship may ever contribute, live and fading together.
     *
     * <p>A capital ship can carry far more actuators than this, which is exactly why the cap
     * exists: the server selects the highest-magnitude actuators and sends only those, so the
     * hardest-burning engines are the ones drawn and the cost of a hull is fixed whatever its
     * thruster count.
     *
     * <p>Twelve rather than the sixteen this shipped with first. Two numbers moved it. A review
     * measured the per-observer wire cost at ADR-0003's own {@code tier-l-capital} — six active
     * ships, not one — and found sixteen took most of the tier's whole
     * {@code high-rate-presentation} share for one effect channel. The same review found the cap
     * was being applied to the live set and the fading set <i>separately</i>, so one hull could
     * draw twice this number; that is now one cap over both, which is what makes this figure the
     * real per-hull bound rather than half of it.
     */
    public static final int MAX_PLUMES_PER_SHIP = 12;

    /**
     * The most plumes every visible ship may contribute together on one client.
     *
     * <p>Eight hulls at the per-ship cap, comfortably past the six {@code tier-l-capital}
     * declares. Over it, the <i>dimmest plumes</i> are dropped rather than whole ships: a review
     * measured the first draft's whole-ship eviction blacking a hull out entirely for up to a
     * heartbeat at a time, which is the exact artefact this feature exists to avoid.
     */
    public static final int MAX_PLUMES_TOTAL = 96;

    /** The most glows one ship collapses to past {@link #lodAggregateMetres()}. */
    public static final int AGGREGATE_GLOWS_PER_SHIP = 3;

    /** Faceted body, hot fragments, frayed tongues, eight flare sectors and two flow flashes. */
    public static final int QUADS_PER_PLUME = 36;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_PLUMES_TOTAL * QUADS_PER_PLUME;

    /**
     * How far a plume's root sits from the actuator's own cell centre, along the exhaust axis.
     *
     * <p>Half a block plus a little. An actuator's published position is the centre of its cell —
     * inside an opaque block, once #130 gives thrusters real blocks — and the renderer disables
     * depth <i>writes</i>, not the depth <i>test</i>, so geometry anchored at the cell centre is
     * occluded by the block's own faces. The shield renderer's old face patches were lifted off
     * their surface for the same reason; this is sized for a block half-extent.
     */
    public static final double NOZZLE_OFFSET_METRES = 0.55;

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

    /** A low-opacity outer tint: violet for engines, blue for trim thrusters. */
    public int haloColorArgb() {
        return actuatorClass == ActuatorClass.MAIN_ENGINE ? 0xFF8C65FF : 0xFF627CFF;
    }

    /** Original pixel-flame color families, selected locally from a visible nozzle block. */
    public enum Palette {
        CYAN(0xFF8CEAFF, 0xFF16B8EF, 0xFF1869C7, 0xFF60D7FF),
        PURPLE(0xFFD8A0FF, 0xFF8C36E8, 0xFF472389, 0xFFB570FF),
        MINT(0xFFB5FFE1, 0xFF43D99B, 0xFF187963, 0xFF8CF4C2),
        ORANGE(0xFFFFD18A, 0xFFFF7C32, 0xFFA43D3B, 0xFFFFAE60);

        private final int coreColorArgb;
        private final int bodyColorArgb;
        private final int fringeColorArgb;
        private final int flareColorArgb;

        Palette(int coreColorArgb, int bodyColorArgb, int fringeColorArgb,
                int flareColorArgb) {
            this.coreColorArgb = coreColorArgb;
            this.bodyColorArgb = bodyColorArgb;
            this.fringeColorArgb = fringeColorArgb;
            this.flareColorArgb = flareColorArgb;
        }

        public int coreColorArgb() {
            return coreColorArgb;
        }

        public int bodyColorArgb() {
            return bodyColorArgb;
        }

        public int fringeColorArgb() {
            return fringeColorArgb;
        }

        public int flareColorArgb() {
            return flareColorArgb;
        }
    }

    /** Fallback when no client-visible block identity is available. */
    public static Palette defaultPalette(ActuatorClass actuatorClass) {
        Objects.requireNonNull(actuatorClass, "actuatorClass");
        return actuatorClass == ActuatorClass.MAIN_ENGINE ? Palette.PURPLE : Palette.CYAN;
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
     * A maneuvering thruster: a short, narrow blue-white jet that is gone almost as soon as the
     * correction it made.
     *
     * @return the thruster style
     */
    public static ThrusterPlumeStyle maneuveringDefaults() {
        return new ThrusterPlumeStyle(
                ActuatorClass.MANEUVERING_THRUSTER, 0.065, 0.28, 0.20, 0.8, 3.2,
                0xFFF2FAFF, 0xFF5ACDFF, 0xFFFF9A3C, 1.0, 0.45, 48.0);
    }

    /**
     * A main engine: every dimension several times the thruster's, so a ship under power and a
     * ship trimming its attitude are unmistakable from the same distance.
     *
     * @return the main engine style
     */
    public static ThrusterPlumeStyle mainEngineDefaults() {
        return new ThrusterPlumeStyle(
                ActuatorClass.MAIN_ENGINE, 0.16, 0.78, 0.15, 2.4, 10.0,
                0xFFE9FFFF, 0xFF58D8FF, 0xFFFF8A2B, 1.0, 0.50, 96.0);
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
