package dev.voidcraft.model.celestial;

/**
 * How much of a celestial object a client is asked to draw (ADR-0025 D6).
 *
 * <p>The ladder exists so that "the whole system is visible" never means "the whole system is
 * loaded". <b>The first three levels do not correspond to loaded chunks</b>, and that is the point: a
 * celestial object is drawn, not simulated. Hulls and emplaced stations occupy blocks, and they are
 * tracked by {@code SectorActivity} rather than by this enum.
 *
 * <p>{@link #SIMULATED} is the exception, and it has a history. An earlier revision carried it with nothing
 * able to produce it, and a review called it a placeholder and removed it. It came back in Issue #38 slice 2
 * (ADR-0109 D6) with the code that assigns it: an observer is told an object is {@code SIMULATED} when it exists
 * as real blocks, is held, and the observer is within its activation range, and a client then draws no glyph for
 * it, because the world draws it.
 *
 * <p><b>Append-only.</b> {@code SpaceCodec} does not persist this today, but a projection codec
 * would; treat the order as fixed.
 */
public enum SpaceLod {

    /** A point of light on the sky shell. No geometry, no texture, no chunks. */
    IMPOSTOR,

    /** A textured disc or band on the sky shell, drawn at a fixed shell radius. */
    SHELL,

    /** Real geometry placed at the projected world position. Still no block world. */
    NEAR_FIELD,

    /**
     * The object exists as real blocks near this observer, so the client draws no glyph for it. It is told
     * only for an object that is realized and held, to an observer within its activation range, never for an
     * object whose blocks are not all placed or are still being verified after a restart.
     */
    SIMULATED
}
