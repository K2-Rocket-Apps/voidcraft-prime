package dev.voidcraft.model.tractor;

import java.util.Objects;

/**
 * How a tractor beam looks, and the budgets that bound drawing one (ADR-0073 D4). Pure numbers and
 * pure functions of time and mode, so every look the renderer draws is unit-testable here.
 *
 * <p>A translucent pale blue-white ribbon from the emitter to the latch point, a glow disc on the
 * emitter and a grip halo on the target. Brightness sweeps toward the source while it pulls and away
 * while it pushes, and the beam shimmers in place while it holds; a chevron travels along it the way
 * the target is being moved, so the mode reads by shape and motion, not by hue. Rising strain
 * brightens the beam, and a beam near breaking flickers.
 *
 * <p>Six quads a beam cannot carry many crests of brightness: a ribbon's colour is interpolated
 * between its two ends only. So the ends are driven half a band out of phase
 * ({@link #BANDS_ALONG_BEAM}), which reads as a sweep, and the travelling chevron
 * ({@link #chevronAlong}) is what carries the direction.
 *
 * <p><b>Tow and dock</b> (ADR-0081 D4). A tow shimmers in place like a hold, since its tether keeps one
 * length, and carries a {@link ChevronShape#BAR} across the beam, a tow bar, travelling toward the emitter
 * the way the tether pulls; a dock sweeps gently toward the emitter at half a pull's pace and carries a
 * {@link ChevronShape#DIAMOND}. Each mode is told apart by shape as well as motion.
 *
 * <p><b>Accessibility.</b> Reduced motion stops the sweep and parks the chevron at the middle (a
 * static gradient from emitter to target remains); reduced flash stops the near-break flicker; the
 * colour-safe palette draws the beam in the Okabe–Ito sky blue, and the chevron carries the mode
 * either way.
 */
public final class TractorBeamStyle {

    /** The most beams one ship's packet carries: 9 + 4 × 59 = 245 bytes, the issue's wire bound. */
    public static final int MAX_BEAMS_PER_SHIP = 4;

    /** The most beams a client draws at once, across every ship. */
    public static final int MAX_BEAMS_DRAWN = 8;

    /** Glow ribbon (two crossed quads), core ribbon, chevron, emitter disc, grip halo. */
    public static final int QUADS_PER_BEAM = 6;

    /** The whole frame's worst case: {@link #MAX_BEAMS_DRAWN} × {@link #QUADS_PER_BEAM}. */
    public static final int MAX_QUADS_PER_FRAME = MAX_BEAMS_DRAWN * QUADS_PER_BEAM;

    /** Beyond this range from the viewer a beam is one ribbon, nothing else. */
    public static final double SINGLE_RIBBON_BEYOND_METRES = 96.0;

    /** The glow ribbon's half-width, metres. */
    public static final double GLOW_HALF_WIDTH_METRES = 0.55;

    /** The core ribbon's half-width, metres. */
    public static final double CORE_HALF_WIDTH_METRES = 0.16;

    /** The glow disc on the emitter, metres. */
    public static final double EMITTER_DISC_RADIUS_METRES = 0.7;

    /** The grip halo on the target, metres. */
    public static final double GRIP_HALO_RADIUS_METRES = 1.1;

    /** The mode chevron's half-size, metres. */
    public static final double CHEVRON_HALF_SIZE_METRES = 0.6;

    /**
     * How far the beam starts outside its emitter's cell centre and stops short of its latch cell's,
     * metres: half a block, so neither end is buried in an opaque block the depth test hides it behind.
     */
    public static final double SURFACE_OFFSET_METRES = 0.5;

    /** Pale blue-white core, ARGB. */
    public static final int CORE_ARGB = 0xE6EAF4FF;

    /** Pale blue glow, ARGB. */
    public static final int GLOW_ARGB = 0x6688B8FF;

    /** The Okabe–Ito sky blue core of the colour-safe palette, ARGB. */
    public static final int COLOR_SAFE_CORE_ARGB = 0xE656B4E9;

    /** The colour-safe glow, ARGB. */
    public static final int COLOR_SAFE_GLOW_ARGB = 0x7056B4E9;

    /**
     * How many bands of brightness lie along a beam: one and a half, so its two ends — the only points
     * a ribbon's colour is set at — are always half a band apart, and the gradient between them sweeps.
     */
    public static final double BANDS_ALONG_BEAM = 1.5;

    /** How fast bands travel, beam lengths' worth of bands per second. */
    public static final double BAND_CYCLES_PER_SECOND = 1.2;

    /** How many times a second the chevron runs the length of the beam. */
    public static final double CHEVRON_CYCLES_PER_SECOND = 0.8;

    /** How far from either end the chevron stays, as a fraction of the beam. */
    public static final double CHEVRON_MARGIN = 0.2;

    /** How fast a holding beam shimmers, cycles per second. */
    public static final double SHIMMER_CYCLES_PER_SECOND = 2.5;

    /** How fast a near-breaking beam flickers, cycles per second. */
    public static final double FLICKER_CYCLES_PER_SECOND = 8.0;

    private TractorBeamStyle() {
    }

    /**
     * The core colour.
     *
     * @param colorSafe whether the viewer chose the colour-safe palette
     * @return ARGB
     */
    public static int coreArgb(boolean colorSafe) {
        return colorSafe ? COLOR_SAFE_CORE_ARGB : CORE_ARGB;
    }

    /**
     * The glow colour.
     *
     * @param colorSafe whether the viewer chose the colour-safe palette
     * @return ARGB
     */
    public static int glowArgb(boolean colorSafe) {
        return colorSafe ? COLOR_SAFE_GLOW_ARGB : GLOW_ARGB;
    }

    /**
     * How bright the beam is at one point along it.
     *
     * <p>Pulling, bands travel from the target toward the emitter; pushing, from the emitter out;
     * holding, the whole beam shimmers in place. With reduced motion none of that moves: the beam
     * is a static gradient, brightest at the emitter.
     *
     * @param mode what the beam is doing
     * @param along where along the beam, {@code 0} at the emitter and {@code 1} at the latch point
     * @param seconds a free-running presentation clock
     * @param motionReduced whether the viewer reduced motion
     * @return a multiplier in {@code [0.4, 1]}
     */
    public static double brightnessAlong(TractorMode mode, double along, double seconds, boolean motionReduced) {
        Objects.requireNonNull(mode, "mode");
        double t = clampUnit(along);
        if (motionReduced) {
            return 1.0 - 0.4 * t;
        }
        double time = Double.isFinite(seconds) ? seconds : 0.0;
        return switch (mode) {
            // A pull draws the bands in toward the source: the phase advances with t and time together.
            case PULL -> band(t * BANDS_ALONG_BEAM + time * BAND_CYCLES_PER_SECOND);
            // A push drives them out toward the target.
            case PUSH -> band(t * BANDS_ALONG_BEAM - time * BAND_CYCLES_PER_SECOND);
            // A dock leads the craft in: the pull's sweep, at half its pace.
            case DOCK -> band(t * BANDS_ALONG_BEAM + time * BAND_CYCLES_PER_SECOND * 0.5);
            // A tow keeps one length, so it shimmers in place like a hold.
            case HOLD, TOW, RELEASE -> 0.8 + 0.2 * Math.sin(2.0 * Math.PI * time * SHIMMER_CYCLES_PER_SECOND);
        };
    }

    /**
     * How strain shows: a working beam is brighter, and one near breaking flickers — unless the
     * viewer reduced flashing, when it only stays at its brightest.
     *
     * @param strainBand the beam's band
     * @param seconds a free-running presentation clock
     * @param flashReduced whether the viewer reduced flashing
     * @return a multiplier in {@code (0, 1]}
     */
    public static double strainIntensity(int strainBand, double seconds, boolean flashReduced) {
        int band = Math.max(0, Math.min(TractorBeamSample.MAX_STRAIN_BAND, strainBand));
        double steady = 0.8 + 0.2 * band / TractorBeamSample.MAX_STRAIN_BAND;
        if (band < TractorBeamSample.MAX_STRAIN_BAND || flashReduced) {
            return steady;
        }
        double time = Double.isFinite(seconds) ? seconds : 0.0;
        boolean dark = Math.floorMod((long) Math.floor(time * FLICKER_CYCLES_PER_SECOND * 2.0), 2L) == 1L;
        return dark ? 0.45 : steady;
    }

    /**
     * Which way the chevron at the middle of the beam points.
     *
     * @param mode what the beam is doing
     * @return {@code -1} toward the emitter (pulling, towing, docking), {@code +1} toward the target
     *     (pushing), {@code 0} for a hold, which draws no chevron
     */
    public static int chevronDirection(TractorMode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case PULL, TOW, DOCK -> -1;
            case PUSH -> 1;
            case HOLD, RELEASE -> 0;
        };
    }

    /** The shape a beam's chevron is drawn in, so a mode reads by shape without colour (ADR-0081 D4). */
    public enum ChevronShape {
        /** No chevron: a hold. */
        NONE,
        /** An arrowhead pointing the way the hull is reeled: a pull or a push. */
        ARROW,
        /** A bar across the beam, a tow bar: a tow. */
        BAR,
        /** A diamond, a docking marker: a dock. */
        DIAMOND
    }

    /**
     * The chevron's shape for a mode.
     *
     * @param mode what the beam is doing
     * @return its shape; {@link ChevronShape#NONE} exactly where {@link #chevronDirection} is zero
     */
    public static ChevronShape chevronShape(TractorMode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case PULL, PUSH -> ChevronShape.ARROW;
            case TOW -> ChevronShape.BAR;
            case DOCK -> ChevronShape.DIAMOND;
            case HOLD, RELEASE -> ChevronShape.NONE;
        };
    }

    /**
     * Where along the beam the chevron is drawn.
     *
     * <p>Pulling, it travels from the latch point to the emitter, over and over; pushing, from the
     * emitter out to the latch point. A hold draws no chevron and answers the middle. With reduced
     * motion it stays at the middle, and its shape alone says which way the target is going.
     *
     * @param mode what the beam is doing
     * @param seconds a free-running presentation clock
     * @param motionReduced whether the viewer reduced motion
     * @return {@code 0} at the emitter to {@code 1} at the latch point, kept inside {@code [0.2, 0.8]} so
     *     the chevron never overlaps the disc or the halo
     */
    public static double chevronAlong(TractorMode mode, double seconds, boolean motionReduced) {
        int direction = chevronDirection(mode);
        if (motionReduced || direction == 0) {
            return 0.5;
        }
        double time = Double.isFinite(seconds) ? seconds : 0.0;
        double cycle = time * CHEVRON_CYCLES_PER_SECOND;
        double progress = cycle - Math.floor(cycle);
        double from = direction > 0 ? 0.0 : 1.0;
        return CHEVRON_MARGIN + (1.0 - 2.0 * CHEVRON_MARGIN) * Math.abs(from - progress);
    }

    private static double band(double phase) {
        return 0.7 + 0.3 * Math.cos(2.0 * Math.PI * phase);
    }

    private static double clampUnit(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
