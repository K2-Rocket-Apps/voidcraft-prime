package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKind;

/**
 * What kind of content object something is (ADR-0109).
 *
 * <p>The class decides how an object is placed, what it is built from when it is realized, and how a
 * client is told about it from afar. It never decides authority: the server owns every object
 * whatever its class. Every class here is block-built, so every one is confined to the dimension's build
 * slab ({@link SlabBand}); slice 3 adds classes that are not blocks, and the property that tells them
 * apart arrives with the code that reads it.
 *
 * <p><b>Append-only.</b> A class is added with the code that realizes it; a constant nothing produces
 * is a placeholder, and ADR-0025 removed one for exactly that reason.
 */
public enum ContentClass {

    /** A rock. It is built as an irregular lump of stone with a little ore in it. */
    ASTEROID(CelestialKind.ASTEROID, 1),

    /** A constructed station: a hub, a ring, spokes and a docking mast, hollow and sealed. */
    STATION(CelestialKind.STATION, 16),

    /** A station that has been wrecked: breached, partly burned, with some salvage left in it. */
    DERELICT(CelestialKind.DERELICT, 16);

    private final CelestialKind celestialKind;
    private final long minimumRadiusMetres;

    ContentClass(CelestialKind celestialKind, long minimumRadiusMetres) {
        this.celestialKind = celestialKind;
        this.minimumRadiusMetres = minimumRadiusMetres;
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
