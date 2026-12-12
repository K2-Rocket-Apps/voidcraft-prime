package dev.voidcraft.client.space;

import java.util.Objects;

/**
 * How much of a planet or moon is worked out for it this frame (Issue #40's level of detail), chosen from how
 * many pixels across it is on the screen and from nothing else.
 *
 * <p>The server already chooses a coarse level of detail by angular size ({@code LodPolicy}) so the client is never
 * told about what it cannot see. This is the client's own, finer and per-frame: a body the size of a few pixels does
 * not need its surface painted, its clouds, its ring's banding or its grain. Pixels, not distance, is the criterion
 * for the reason {@code LodPolicy}'s is angular size: it needs no retuning for a new body or a new window.
 *
 * <p>It never changes <b>what</b> is drawn, only how well: a body keeps its place, its size, its turn and its
 * lighting at every tier, so a change of tier is a change in fine detail and not a pop. The threshold on each side
 * of a boundary differs by {@link #HYSTERESIS}, so a body sitting on a boundary does not flicker between two.
 *
 * <p>Nothing here is authoritative and nothing reads it back: it decides how a picture is drawn, never where
 * anything is, never navigation or a transition (Issue #40's invariant).
 */
public enum BodyDetail {

    /** Too small to hold a surface: the plain lit disc, and no map is painted or kept for it. */
    DISC,

    /** The cube with its surface, atmosphere and ring, but no cloud deck, no grain and no ring banding. */
    SIMPLE,

    /** Everything: surface, grain, clouds, atmosphere, ring bands and the planet's shadow across the ring. */
    FULL;

    /** Below this many pixels across a body is a {@link #DISC}. */
    public static final double DISC_BELOW_PIXELS = 10.0;

    /** From this many pixels across a body is {@link #FULL}. */
    public static final double FULL_FROM_PIXELS = 96.0;

    /** How far past a boundary a body must go before its tier changes back: 25%. */
    public static final double HYSTERESIS = 1.25;

    /**
     * The tier for a body.
     *
     * @param diameterPixels how many pixels across the body's disc is on screen
     * @param previous the tier it had last frame, or {@code null} for a body seen for the first time
     * @param cap the best tier this frame may use (a fast graphics setting, the viewscreen's reduced pass, an
     *     explicit setting); a body is never given more than this
     * @return the tier
     */
    public static BodyDetail choose(double diameterPixels, BodyDetail previous, BodyDetail cap) {
        Objects.requireNonNull(cap, "cap");
        double discBelow = DISC_BELOW_PIXELS;
        double fullFrom = FULL_FROM_PIXELS;
        if (previous == DISC) {
            discBelow *= HYSTERESIS;
        } else if (previous == SIMPLE) {
            discBelow /= HYSTERESIS;
            fullFrom *= HYSTERESIS;
        } else if (previous == FULL) {
            fullFrom /= HYSTERESIS;
        }
        // A NaN size falls through to the smallest tier, the safe direction.
        BodyDetail tier = !(diameterPixels >= discBelow) ? DISC : diameterPixels < fullFrom ? SIMPLE : FULL;
        return tier.ordinal() > cap.ordinal() ? cap : tier;
    }

    /**
     * The best tier a frame may give any body: the graphics setting and the pass lower it, and an explicit setting
     * lowers it further, and nothing raises it.
     *
     * @param fancy whether the graphics setting asks for the richer sky (vanilla's Fast graphics does not)
     * @param secondaryPass whether this is the viewscreen's nested hull-camera pass, which is always the reduced one
     *     (ADR-0060 D6)
     * @param setting the startup setting ({@code -Dvoidcraft.space.bodyDetail}), {@link #FULL} when none is given
     * @return the cap
     */
    public static BodyDetail capFor(boolean fancy, boolean secondaryPass, BodyDetail setting) {
        Objects.requireNonNull(setting, "setting");
        BodyDetail graphics = fancy && !secondaryPass ? FULL : SIMPLE;
        return setting.ordinal() < graphics.ordinal() ? setting : graphics;
    }

    /**
     * @param text a setting's value: {@code full}, {@code simple} or {@code disc}, in any case
     * @param fallback what to use for anything else
     * @return the tier it names
     */
    public static BodyDetail parse(String text, BodyDetail fallback) {
        if (text != null) {
            for (BodyDetail tier : values()) {
                if (tier.name().equalsIgnoreCase(text.trim())) {
                    return tier;
                }
            }
        }
        return fallback;
    }
}
