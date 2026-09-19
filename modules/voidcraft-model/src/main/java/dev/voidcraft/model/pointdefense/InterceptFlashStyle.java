package dev.voidcraft.model.pointdefense;

/**
 * Fixed presentation constants for the flash that marks a point-defense kill.
 *
 * <p>A kill flash is drawn where the server committed an interception, and only there: the client
 * never decides that a round was stopped. It is deliberately <b>compact and brief</b> — a bright
 * point of light with a small cross of spikes, gone in a third of a second — because nothing was
 * hulled. A round shot down in space has no hull to burn and no debris to throw, and a flash sized
 * or coloured like a warhead detonating on armour would tell a crew the wrong thing about what had
 * just happened to them. {@link #MAX_HALF_SIZE_METRES} and {@link #MAX_LIFETIME_TICKS} are the
 * bounds that keep it that way, and a test holds the style inside them.
 *
 * <p>The bounds exist for the other half of that: whatever draws a hull-impact explosion is a
 * separate effect with its own style, and this one being visibly smaller and shorter than any
 * explosion is what lets a crew tell "stopped short" from "struck".
 */
public final class InterceptFlashStyle {

    /** Half the edge of the bright inner square, in metres. */
    public static final double CORE_HALF_SIZE_METRES = 0.45;

    /** Half the edge of the softer outer square, and the length of each spike, in metres. */
    public static final double GLOW_HALF_SIZE_METRES = 1.1;

    /** The largest half size any kill flash may have, in metres. */
    public static final double MAX_HALF_SIZE_METRES = 1.5;

    /** How many client ticks a kill flash stays visible. */
    public static final int LIFETIME_TICKS = 6;

    /** The longest a kill flash may live, in client ticks. */
    public static final int MAX_LIFETIME_TICKS = 8;

    /** Half the width of one spike, in metres. */
    public static final double SPIKE_HALF_WIDTH_METRES = 0.06;

    /** Packed ARGB of the inner square: white. */
    public static final int CORE_COLOR_ARGB = 0xFFFFFFFF;

    /** Packed ARGB of the outer square and the spikes: a green-white that belongs to the tracers. */
    public static final int GLOW_COLOR_ARGB = 0xFFB8FFC8;

    /** The glow's share of the flash's alpha; below the core's. */
    public static final double GLOW_ALPHA_SCALE = 0.55;

    /** The range past which a flash is not drawn, in metres: the broadcast interest radius. */
    public static final double MAX_DRAW_RANGE_METRES = 192.0;

    /** The most flashes ever held live at once. */
    public static final int MAX_ACTIVE_FLASHES = 16;

    /** Quads one flash contributes: the glow square, the core square, and two crossed spikes. */
    public static final int QUADS_PER_FLASH = 4;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_FLASHES * QUADS_PER_FLASH;

    private InterceptFlashStyle() {
    }
}
