package dev.voidcraft.model.celestial;

/**
 * How much of a celestial object a client is asked to draw (ADR-0025 D6).
 *
 * <p>The ladder exists so that "the whole system is visible" never means "the whole system is
 * loaded". Only {@link #SIMULATED} corresponds to loaded chunks, and no angular size can reach
 * it: it is set by the server's sector-activity record for hulls that genuinely occupy blocks.
 */
public enum SpaceLod {

    /** A point of light on the sky shell. No geometry, no texture, no chunks. */
    IMPOSTOR,

    /** A textured disc or band on the sky shell, drawn at a fixed shell radius. */
    SHELL,

    /** Real geometry placed at the projected world position. Still no block world. */
    NEAR_FIELD,

    /**
     * Loaded blocks — a ship or an emplaced station.
     *
     * <p>Never selected from an angular size. The server's sector activity is the only thing that
     * assigns it, because it is the only thing that knows what is actually loaded.
     */
    SIMULATED
}
