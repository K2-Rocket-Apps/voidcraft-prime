package dev.voidcraft.model.projectile;

/**
 * Fixed presentation constants for the flash a guided round's launch produces at the tube.
 *
 * <p>A launch flash is drawn where the server committed a launch, and only there: the client never
 * decides that a round left its tube. It mirrors {@code InterceptFlashStyle} in shape — a bright
 * point of light, gone in a third of a second — but not in colour: a kill flash is deliberately
 * generic because an interception has no munition family left to name, while a launch event always
 * carries one, so this flash's glow takes the round's own {@code MunitionVisualStyle.glowColorArgb()}
 * at render time rather than a fixed colour of its own.
 */
public final class LaunchFlashStyle {

    /** Half the edge of the bright inner square, in metres. */
    public static final double CORE_HALF_SIZE_METRES = 0.4;

    /** Half the edge of the softer, munition-coloured outer square, in metres. */
    public static final double GLOW_HALF_SIZE_METRES = 1.0;

    /** How many client ticks a launch flash stays visible. */
    public static final int LIFETIME_TICKS = 6;

    /** Packed ARGB of the inner square: white, exactly like every other weapon flash's core. */
    public static final int CORE_COLOR_ARGB = 0xFFFFFFFF;

    /** The glow's share of the flash's alpha; below the core's. */
    public static final double GLOW_ALPHA_SCALE = 0.6;

    /** The range past which a flash is not drawn, in metres: the broadcast interest radius. */
    public static final double MAX_DRAW_RANGE_METRES = 192.0;

    /** The most flashes ever held live at once. */
    public static final int MAX_ACTIVE_FLASHES = 16;

    /** Quads one flash contributes: the core square and the glow square. */
    public static final int QUADS_PER_FLASH = 2;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_FLASHES * QUADS_PER_FLASH;

    private LaunchFlashStyle() {
    }
}
