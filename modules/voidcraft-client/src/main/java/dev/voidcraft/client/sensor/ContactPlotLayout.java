package dev.voidcraft.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.model.ewar.InterferenceBand;

/**
 * The tactical plot's geometry: where a bearing and a range fraction land on screen, how a
 * contact's disclosed region is stippled, how large its marker is, and where the interference
 * speckles fall.
 *
 * <p>Every method is arithmetic on primitives and returns a primitive, so the renderer's per-frame
 * loop allocates nothing and this class is proved without a screen. The engine has no arc or
 * polygon primitive for a screen, only filled rectangles, so a region is drawn as a grid of small
 * squares placed by {@link #sampleBearing} and {@link #sampleRange}, the way the lock ring is a ring of
 * squares.
 *
 * <p>Bearings are clockwise from north and north is up; screen {@code y} grows downwards.
 */
public final class ContactPlotLayout {

    /** How many range rings the plot draws: the quarters of the plot's radius. */
    public static final int RANGE_RINGS = 4;

    /** Dots per range ring. */
    public static final int RING_DOTS = 48;

    /** The most angular samples one region is stippled with. */
    public static final int MAX_ANGULAR_SAMPLES = 10;

    /** The most radial samples one region is stippled with. */
    public static final int MAX_RADIAL_SAMPLES = 4;

    /** Pixels between two neighbouring samples, roughly: dense enough to read as an area. */
    private static final double SAMPLE_SPACING_PIXELS = 4.0;

    /**
     * How far the loosest fix widens a region beyond its disclosed edges, as a fraction of the
     * region's own width on each side. A vague fix reads as a smear wider than its buckets; a tight
     * one is drawn at its buckets' edges and no tighter.
     */
    public static final double LOOSEST_SPREAD = 0.5;

    /** How far past the rim an open outer band's ticks reach, in pixels. */
    public static final int OPEN_TICK_PIXELS = 3;

    private ContactPlotLayout() {
    }

    /**
     * The horizontal screen offset of a point on the plot.
     *
     * @param bearingDegrees clockwise from north
     * @param fraction how far out, as a fraction of the radius
     * @param radius the plot's radius in pixels
     * @return the offset from the centre, positive to the right (east)
     */
    public static int offsetX(double bearingDegrees, double fraction, int radius) {
        return (int) Math.round(fraction * radius * Math.sin(Math.toRadians(bearingDegrees)));
    }

    /**
     * The vertical screen offset of a point on the plot.
     *
     * @param bearingDegrees clockwise from north
     * @param fraction how far out, as a fraction of the radius
     * @param radius the plot's radius in pixels
     * @return the offset from the centre, positive downwards (south)
     */
    public static int offsetY(double bearingDegrees, double fraction, int radius) {
        return (int) Math.round(-fraction * radius * Math.cos(Math.toRadians(bearingDegrees)));
    }

    /**
     * How far a contact's region is widened beyond its disclosed edges, as a fraction of its own
     * width on each side.
     *
     * @param band the uncertainty band, 0 the tightest
     * @param bandCount how many bands the scale has
     * @return 0 for the tightest band, up to {@link #LOOSEST_SPREAD} for the loosest
     */
    public static double spread(int band, int bandCount) {
        if (bandCount <= 1) {
            return 0.0;
        }
        int clamped = Math.max(0, Math.min(band, bandCount - 1));
        return LOOSEST_SPREAD * clamped / (bandCount - 1);
    }

    /**
     * How many angular samples stipple a region.
     *
     * @param contact the contact
     * @param radius the plot's radius in pixels
     * @return between 2 and {@link #MAX_ANGULAR_SAMPLES}
     */
    public static int angularSamples(ContactPlot.Contact contact, int radius) {
        double width = widenedBearingTo(contact) - widenedBearingFrom(contact);
        double arc = Math.toRadians(width) * radius * (widenedRangeFrom(contact) + widenedRangeTo(contact)) / 2.0;
        return clamp((int) Math.round(arc / SAMPLE_SPACING_PIXELS), 2, MAX_ANGULAR_SAMPLES);
    }

    /**
     * How many radial samples stipple a region.
     *
     * @param contact the contact
     * @param radius the plot's radius in pixels
     * @return between 1 and {@link #MAX_RADIAL_SAMPLES}
     */
    public static int radialSamples(ContactPlot.Contact contact, int radius) {
        double depth = (widenedRangeTo(contact) - widenedRangeFrom(contact)) * radius;
        return clamp((int) Math.round(depth / SAMPLE_SPACING_PIXELS), 1, MAX_RADIAL_SAMPLES);
    }

    /**
     * The bearing of one angular sample, at the centre of its cell of the widened sector.
     *
     * @param contact the contact
     * @param index the sample, 0-based
     * @param count how many angular samples there are
     * @return the bearing in degrees, clockwise from north; may fall outside 0..360 when a widened
     *     sector crosses north, which the trigonometry handles
     */
    public static double sampleBearing(ContactPlot.Contact contact, int index, int count) {
        double from = widenedBearingFrom(contact);
        double to = widenedBearingTo(contact);
        return from + (to - from) * (index + 0.5) / count;
    }

    /**
     * The range fraction of one radial sample, at the centre of its cell of the widened band.
     *
     * @param contact the contact
     * @param index the sample, 0-based
     * @param count how many radial samples there are
     * @return the fraction of the radius, 0 to 1
     */
    public static double sampleRange(ContactPlot.Contact contact, int index, int count) {
        double from = widenedRangeFrom(contact);
        double to = widenedRangeTo(contact);
        return from + (to - from) * (index + 0.5) / count;
    }

    /**
     * The bearing a contact's label and lock ring are anchored at: the middle of its disclosed
     * sector.
     *
     * <p>The anchor is where the plot hangs a contact's name, not where it claims the contact is. It
     * sits on the region's outer edge, so nothing marks the inside of the region as the position:
     * the region itself, stippled and outlined, is the mark.
     *
     * @param contact the contact
     * @return degrees clockwise from north
     */
    public static double anchorBearing(ContactPlot.Contact contact) {
        return (contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0;
    }

    /**
     * The range fraction a contact's label and lock ring are anchored at: the outer edge of its
     * widened region, which is the rim for an open outer band.
     *
     * @param contact the contact
     * @return the fraction of the radius
     */
    public static double anchorRange(ContactPlot.Contact contact) {
        return widenedRangeTo(contact);
    }

    /**
     * Whether a contact's region runs past the plot's rim.
     *
     * <p>The server clamps range to its scale before bucketing it, so the outermost range band means
     * "at least this far", not "between here and the rim". A region in it is drawn open: no outer
     * edge, and ticks pointing outward past the rim.
     *
     * @param contact the contact
     * @return true when the range was disclosed and is the outermost band
     */
    public static boolean openBeyondRim(ContactPlot.Contact contact) {
        boolean ranged = contact.placement() == ContactPlot.Placement.PLOTTED
                || contact.placement() == ContactPlot.Placement.RANGE_ONLY;
        return ranged && contact.rangeTo() >= 1.0;
    }

    /**
     * The inner edge of a contact's widened region, as a fraction of the radius.
     *
     * @param contact the contact
     * @return the fraction
     */
    public static double outlineInner(ContactPlot.Contact contact) {
        return widenedRangeFrom(contact);
    }

    /**
     * The bearing of one point on the widened region's arc edges, from its first edge to its last
     * inclusive.
     *
     * @param contact the contact
     * @param index the point, 0 to {@code count - 1}
     * @param count how many points each arc has, at least two
     * @return degrees clockwise from north
     */
    public static double outlineBearing(ContactPlot.Contact contact, int index, int count) {
        double from = widenedBearingFrom(contact);
        double to = widenedBearingTo(contact);
        return from + (to - from) * index / (count - 1);
    }

    /**
     * The bearing of the widened region's first radial edge.
     *
     * @param contact the contact
     * @return degrees clockwise from north
     */
    public static double outlineBearingFrom(ContactPlot.Contact contact) {
        return widenedBearingFrom(contact);
    }

    /**
     * The bearing of the widened region's last radial edge.
     *
     * @param contact the contact
     * @return degrees clockwise from north
     */
    public static double outlineBearingTo(ContactPlot.Contact contact) {
        return widenedBearingTo(contact);
    }

    /**
     * Whether the region has radial edges at all: a region spanning the whole circle does not.
     *
     * @param contact the contact
     * @return false for a region with no disclosed bearing
     */
    public static boolean hasRadialEdges(ContactPlot.Contact contact) {
        return !fullCircle(contact);
    }

    /**
     * The state a contact's cue is read from: stale memory first, then whether it is identified at
     * all. An identified, live contact is {@link ConsoleState#NORMAL}, which carries no cue.
     *
     * @param contact the contact
     * @return the state whose cue it takes
     */
    public static ConsoleState stateOf(ContactPlot.Contact contact) {
        if (contact.freshness() == ContactPlot.Freshness.STALE || contact.freshness() == ContactPlot.Freshness.LOST) {
            return ConsoleState.STALE;
        }
        return contact.identification().identified() ? ConsoleState.NORMAL : ConsoleState.UNKNOWN_AFFILIATION;
    }

    /**
     * The colour a contact is drawn in.
     *
     * <p>Stale and unidentified contacts take their states' colours. An identified contact takes
     * {@link ConsolePalette#TEXT_INFO}, the palette's information colour, and deliberately not
     * {@link ConsoleState#NORMAL}'s: that is the severity ramp's first step, which is also
     * {@link ConsoleState#FRIENDLY}'s colour, and a disclosed relation is a bucket that nothing on
     * the client maps to a side. Painting it green would be the guess the plot is not allowed to make.
     *
     * @param contact the contact
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int colourOf(ContactPlot.Contact contact, AccessibilityConfig config) {
        ConsoleState state = stateOf(contact);
        return state == ConsoleState.NORMAL ? ConsolePalette.TEXT_INFO : ConsolePalette.stateArgb(state, config);
    }

    /**
     * The state the interference overlay is drawn in, matching the lock indicator's own reading of
     * the same band: a light band warns, a moderate or severe one is critical.
     *
     * @param band the band
     * @return its state
     */
    public static ConsoleState jammingStateOf(InterferenceBand band) {
        return switch (band) {
            case NONE -> ConsoleState.NORMAL;
            case LIGHT -> ConsoleState.WARNING;
            case MODERATE, SEVERE -> ConsoleState.CRITICAL;
        };
    }

    /**
     * The seed the interference speckles are scattered with this frame. They shimmer, re-scattering
     * two and a half times a second, under the usual three-per-second flash guidance, unless
     * the viewer reduced motion or flashing, in which case they hold
     * still.
     *
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     * @return the seed
     */
    public static long speckleSeed(long tick, AccessibilityConfig config) {
        if (config.motionReduced() || config.flashReduced()) {
            return 0L;
        }
        return tick / 8L;
    }

    /**
     * One interference speckle's horizontal offset. Speckles are spread evenly over the whole disc
     * by area, whatever the contacts are, because the band carries no direction to concentrate them
     * in.
     *
     * @param index the speckle
     * @param seed this frame's seed
     * @param radius the plot's radius in pixels
     * @return the offset from the centre
     */
    public static int speckleX(int index, long seed, int radius) {
        return offsetX(speckleBearing(index, seed), speckleRange(index, seed), radius);
    }

    /**
     * One interference speckle's vertical offset.
     *
     * @param index the speckle
     * @param seed this frame's seed
     * @param radius the plot's radius in pixels
     * @return the offset from the centre
     */
    public static int speckleY(int index, long seed, int radius) {
        return offsetY(speckleBearing(index, seed), speckleRange(index, seed), radius);
    }

    /**
     * A colour with its alpha scaled, so a faded contact or a faint ring keeps its palette hue.
     *
     * @param argb a packed {@code 0xAARRGGBB} colour
     * @param factor how much of its alpha to keep, clamped to {@code [0, 1]}
     * @return the colour with its alpha scaled
     */
    public static int withAlpha(int argb, double factor) {
        double clamped = Double.isNaN(factor) ? 0.0 : Math.max(0.0, Math.min(1.0, factor));
        int alpha = (int) Math.round(((argb >>> 24) & 0xFF) * clamped);
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }

    private static double speckleBearing(int index, long seed) {
        return unit(mix(index * 2L, seed)) * 360.0;
    }

    private static double speckleRange(int index, long seed) {
        // The square root spreads speckles evenly by area rather than bunching them at the centre.
        return Math.sqrt(unit(mix(index * 2L + 1L, seed)));
    }

    /** A 64-bit finaliser (SplitMix64's), so neighbouring indices land far apart. */
    private static long mix(long value, long seed) {
        long z = value * 0x9E3779B97F4A7C15L + seed * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }

    private static double widenedBearingFrom(ContactPlot.Contact contact) {
        if (fullCircle(contact)) {
            return 0.0;
        }
        double width = contact.bearingToDegrees() - contact.bearingFromDegrees();
        return contact.bearingFromDegrees() - width * spread(contact.uncertaintyBand(), contact.uncertaintyBandCount());
    }

    private static double widenedBearingTo(ContactPlot.Contact contact) {
        if (fullCircle(contact)) {
            return 360.0;
        }
        double width = contact.bearingToDegrees() - contact.bearingFromDegrees();
        return contact.bearingToDegrees() + width * spread(contact.uncertaintyBand(), contact.uncertaintyBandCount());
    }

    private static double widenedRangeFrom(ContactPlot.Contact contact) {
        double depth = contact.rangeTo() - contact.rangeFrom();
        double spread = spread(contact.uncertaintyBand(), contact.uncertaintyBandCount());
        double widened = contact.rangeFrom() - depth * spread;
        return Math.max(0.0, widened);
    }

    private static double widenedRangeTo(ContactPlot.Contact contact) {
        double depth = contact.rangeTo() - contact.rangeFrom();
        double widened = contact.rangeTo() + depth * spread(contact.uncertaintyBand(), contact.uncertaintyBandCount());
        return Math.min(1.0, widened);
    }

    private static boolean fullCircle(ContactPlot.Contact contact) {
        return contact.bearingFromDegrees() <= 0.0 && contact.bearingToDegrees() >= 360.0;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
