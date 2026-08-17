package dev.voidcraft.model.celestial;

/**
 * How much of a celestial object a client is asked to draw (ADR-0025 D6).
 *
 * <p>The ladder exists so that "the whole system is visible" never means "the whole system is
 * loaded". <b>No level here corresponds to loaded chunks</b>, and that is the point: a celestial
 * object is drawn, never simulated. Hulls and emplaced stations occupy blocks, and they are
 * tracked by {@code SectorActivity} rather than by this enum.
 *
 * <p>An earlier revision carried a fourth constant, {@code SIMULATED}, for exactly that case.
 * Nothing could produce it — {@code SectorActivity} does not deal in levels of detail — so a
 * review called it what it was, a placeholder, and it was removed. When a later issue gives a
 * celestial object real loaded blocks, the constant comes back with the code that assigns it.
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
    NEAR_FIELD
}
