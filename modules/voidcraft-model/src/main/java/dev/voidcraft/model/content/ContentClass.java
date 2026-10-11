package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKind;

/**
 * What kind of content object something is (ADR-0109).
 *
 * <p>The class decides how an object is placed, what it is built from when it is realized, and how a
 * client is told about it from afar. It never decides authority: the server owns every object
 * whatever its class. A block-built class ({@link #blockBuilt}) is confined to the dimension's build slab
 * ({@link SlabBand}); an anomaly and a vessel are not blocks and are not confined to it (ADR-0109 D7).
 *
 * <p><b>Append-only.</b> A class is added with the code that realizes it; a constant nothing produces
 * is a placeholder, and ADR-0025 removed one for exactly that reason.
 */
public enum ContentClass {

    /** A rock. It is built as an irregular lump of stone with a little ore in it. */
    ASTEROID(CelestialKind.ASTEROID, 1, true),

    /** A constructed station: a hub, a ring, spokes and a docking mast, hollow and sealed. */
    STATION(CelestialKind.STATION, 16, true),

    /** A station that has been wrecked: breached, partly burned, with some salvage left in it. */
    DERELICT(CelestialKind.DERELICT, 16, true),

    /**
     * A field of space with an effect (slice 3, ADR-0109 D10), hidden until a player enters it. Its first and only
     * example is the ion current, which pushes weightless players; the class is the effect, and a second anomaly
     * will add the field that says which. It is not blocks, and it is placed by a curated entry only.
     */
    ANOMALY(CelestialKind.ANOMALY, 1, false),

    /**
     * A ship that already exists, tracked (slice 3, ADR-0109 D11). It is declared under {@code vessels}, never as a
     * type, and its place is the ship's, not a position the content states.
     */
    VESSEL(CelestialKind.VESSEL, 1, false);

    private final CelestialKind celestialKind;
    private final long minimumRadiusMetres;
    private final boolean blockBuilt;

    ContentClass(CelestialKind celestialKind, long minimumRadiusMetres, boolean blockBuilt) {
        this.celestialKind = celestialKind;
        this.minimumRadiusMetres = minimumRadiusMetres;
        this.blockBuilt = blockBuilt;
    }

    /**
     * @return whether objects of this class are made of blocks: realized by activation, built from a blueprint and
     *     confined to the build slab. An anomaly and a vessel are not.
     */
    public boolean blockBuilt() {
        return blockBuilt;
    }

    /** @return the kind a client is told an object of this class is */
    public CelestialKind celestialKind() {
        return celestialKind;
    }

    /**
     * @return the smallest radius an object of this class can be built at: a station's ring, spokes and hub
     *     need room, so 16 m
     */
    public long minimumRadiusMetres() {
        return minimumRadiusMetres;
    }
}
