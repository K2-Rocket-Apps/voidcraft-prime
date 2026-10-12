package dev.voidcraft.model.celestial;

/**
 * What a registered celestial object is.
 *
 * <p>The kind drives presentation and the default level of detail, never simulation authority.
 * ADR-0025 D5 is explicit that no kind here implies a loaded block world: a planet is registry
 * data and a rendered projection until a later issue gives it a surface, and a station is a
 * normal Voidcraft ship that happens to hold station.
 *
 * <p><b>Append-only.</b> {@code SpaceCodec} writes the ordinal, so reordering or removing a
 * constant would silently reinterpret every saved world.
 */
public enum CelestialKind {

    /** A star. Emits light in presentation and anchors a system. */
    STAR,

    /** A planet orbiting a star. */
    PLANET,

    /** A natural satellite orbiting a planet. */
    MOON,

    /** A belt or ring of small bodies, drawn as a band rather than as a disc. */
    FIELD,

    /** A constructed station: a fixed navigation reference, not a simulated hull. */
    STATION,

    /** A navigation waypoint with no body — a jump point, a survey marker, a rendezvous. */
    WAYPOINT,

    /**
     * One rock of a content region (ADR-0109). It is never a registry body: the registry's caps and
     * its save-everything persistence suit stars and planets, not a hundred thousand rocks.
     */
    ASTEROID,

    /**
     * A wrecked station (ADR-0109): a block-built structure with salvage in it, drawn from afar as a dull
     * lit disc. It is its own kind so a client and, later, a navigation display can tell a wreck from a
     * working station.
     */
    DERELICT,

    /**
     * A field with an effect on whoever is in it (Issue #38 slice 3, ADR-0109 D10): drawn from afar as a faint glow,
     * and only to a player who has entered it. It is never a registry body.
     */
    ANOMALY,

    /**
     * A ship that already exists, tracked by content (Issue #38 slice 3, ADR-0109 D11): drawn from afar as a small
     * lit hull, to everyone within naked-eye range except the crew aboard it.
     */
    VESSEL
}
