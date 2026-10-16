package dev.voidcraft.model.space;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable space-topology failures.
 *
 * <p>A code no operation can return is a placeholder, so {@code SectorLayoutTest.Faults} pins the
 * exact set by name as well as asserting that each declares a handling class. An earlier revision
 * carried {@code UNKNOWN_OBSERVER} with nothing able to produce it; a review found it and it was
 * removed, which is what the by-name pin exists to catch next time.
 */
public enum SpaceFaultCode {

    /**
     * A world point or sector index lies outside the configured sector envelope.
     *
     * <p>Produced by {@code SectorLayout.sectorOf} and {@code centreOf}, by
     * {@code SectorActivity.placeShip}, {@code placeObserver}, and {@code reserve}, and by
     * the {@code SystemDescriptor} placement conversions. ADR-0025 D2 makes the envelope a hard
     * bound rather than a suggestion: a coordinate beyond it is one Minecraft cannot store a
     * chunk for.
     */
    OUTSIDE_ENVELOPE(FaultClass.DEGRADED),

    /**
     * A neighbourhood radius above the configured maximum.
     *
     * <p>Produced by {@code SectorLayout.neighbourhood}. The cap is what keeps interest work
     * bounded; an unbounded radius is an all-sector scan wearing a parameter.
     */
    RADIUS_TOO_LARGE(FaultClass.DEGRADED),

    /**
     * A system's placement would put one of its bodies outside the sector envelope.
     *
     * <p>Produced by {@code SystemDescriptor.worldPointOf}. Either the system's scale is too
     * coarse or its anchor sector is too close to the envelope edge.
     */
    SYSTEM_EXTENT_EXCEEDED(FaultClass.DEGRADED),

    /**
     * The registry holds no system under that key.
     *
     * <p>Produced by every registry read and by body registration.
     */
    UNKNOWN_SYSTEM(FaultClass.DEGRADED),

    /**
     * The registry holds no body under that key.
     *
     * <p>Produced by registry reads and by ephemeris evaluation.
     */
    UNKNOWN_BODY(FaultClass.DEGRADED),

    /**
     * A key that is already registered.
     *
     * <p>Produced by system and body registration. Silently replacing a body would change every
     * orbit hanging off it without a revision anybody could see.
     */
    DUPLICATE_KEY(FaultClass.DEGRADED),

    /**
     * An orbit names a parent the registry does not hold, or a parent in another system.
     *
     * <p>Produced by body registration and by load. At load this is the invalid-reference case:
     * the body is quarantined rather than dropped, so the reference can be repaired.
     *
     * <p>This is also what a persisted <i>cycle</i> presents as. There is deliberately no
     * {@code ORBIT_CYCLE} code: a parent must already be admitted before its child is, so the
     * orbit graph is acyclic by construction and a cycle in a file is a set of bodies whose
     * parents never resolve. A code no operation can return would be a placeholder.
     */
    ORBIT_PARENT_MISSING(FaultClass.DEGRADED),

    /**
     * An orbit chain deeper than the configured maximum.
     *
     * <p>Produced by body registration. Depth is what bounds one ephemeris evaluation.
     */
    ORBIT_TOO_DEEP(FaultClass.DEGRADED),

    /**
     * The registry is at its configured body capacity.
     *
     * <p>Produced by body registration. ADR-0003's memory budget is a bound on this registry too.
     */
    REGISTRY_FULL(FaultClass.DEGRADED),

    /**
     * The sector already holds its configured maximum of active ships.
     *
     * <p>Produced by sector activation and by a transition's prepare stage.
     */
    SECTOR_AT_CAPACITY(FaultClass.DEGRADED),

    /**
     * The destination sector is the one the hull is already in.
     *
     * <p>Produced by {@code SpaceTransitionPipeline.prepare}. Moving within a sector is ordinary
     * flight and needs no transaction; asking for one is a caller error worth naming rather than
     * a no-op worth hiding.
     */
    SAME_SECTOR(FaultClass.DEGRADED),

    /**
     * The ship already has an unsettled transition.
     *
     * <p>Produced by {@code SpaceTransitionPipeline.prepare}. Two in-flight transfers of one hull
     * is how a ship ends up in both sectors, or neither.
     */
    TRANSITION_IN_PROGRESS(FaultClass.TRANSIENT),

    /**
     * No transition is recorded under that id.
     *
     * <p>Produced by commit, settle, and rollback.
     */
    TRANSITION_UNKNOWN(FaultClass.DEGRADED),

    /**
     * The transition is not in the stage this call requires.
     *
     * <p>Produced by commit, settle, and rollback. Stage order is the transaction.
     */
    TRANSITION_STAGE_INVALID(FaultClass.DEGRADED),

    /**
     * The engine cannot move a ship between sectors.
     *
     * <p>Produced by the commit stage when the bound {@code ShipRelocationPort} declines.
     * ADR-0001 recorded that Valkyrien Skies 2.4.11 publishes no approved teleport contract, so
     * {@code ShipRelocationPort.unsupported()} — the implementation a Valkyrien Skies adapter will
     * bind when this pipeline is wired into the tick loop — declines, and this code is what a
     * caller sees. Nothing binds it yet; the transaction around it is exercised against both a
     * port that can move a hull and that one.
     */
    RELOCATION_UNSUPPORTED(FaultClass.DEGRADED),

    /**
     * The ship is not loaded, or the handle names a superseded incarnation.
     *
     * <p>Produced by sector activation and by the transition stages.
     */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /**
     * A celestial key whose namespace or path is not ASCII or is longer than
     * {@code CelestialKey.MAX_REPLICABLE_PART_CHARS}, so no client could be told about it.
     *
     * <p>Produced by system and body registration, and so by load, which quarantines the body or
     * holds the system rather than dropping it (Issue #37).
     */
    KEY_NOT_REPLICABLE(FaultClass.DEGRADED),

    /**
     * A distribution or curated object names a content type the catalog does not hold.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38, ADR-0109 D3), which quarantines the
     * element and reports it rather than refusing the pack.
     */
    UNKNOWN_TYPE(FaultClass.DEGRADED),

    /**
     * A distribution names a region the catalog does not hold.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38).
     */
    UNKNOWN_REGION(FaultClass.DEGRADED),

    /**
     * A distribution would take the catalog's expected object count past
     * {@code ContentLimits.maxAddressableObjects}, and so is refused.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38).
     */
    ADDRESSABLE_OVER_BUDGET(FaultClass.DEGRADED),

    /**
     * A curated object's height would put part of it outside the world's band, where no block of that
     * generation can exist, or a curated object or type is larger than the band's radius ceiling.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38, Issue #415).
     */
    NOT_IN_SLAB(FaultClass.DEGRADED),

    /**
     * A world is pinned to a placement generation this build does not implement, so procedural
     * objects cannot be planned and curated ones continue alone.
     *
     * <p>Produced by {@code ObjectPlanner.create} (Issue #38, ADR-0109 D2).
     */
    GENERATION_UNSUPPORTED(FaultClass.DEGRADED),

    /**
     * A curated station or derelict whose radius is below the minimum its class can be built at.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38 slice 2): a ring, spokes and a hub do not
     * fit in a few metres, and a blueprint refuses a radius it cannot honour.
     */
    RADIUS_BELOW_CLASS_MINIMUM(FaultClass.DEGRADED),

    /**
     * A distribution names a type of a class that is not made of blocks (an anomaly): such an object is placed by
     * a curated entry only, because procedural placement is a disc in the build slab.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #38 slice 3).
     */
    CLASS_NOT_DISTRIBUTABLE(FaultClass.DEGRADED),

    /**
     * A world's pinned band does not lie inside the dimension the server actually has, so a block cannot exist
     * where an object of that generation may be placed.
     *
     * <p>Reported by {@code SlabBand.requireContainedIn} (Issue #415, ADR-0113 D3), which the space runtime
     * calls at boot. Block realization asks the same question through {@code RealizationWorld.holdsBand} and
     * defers the object with the activation cause of the same name, which carries no fault.
     */
    BAND_NOT_IN_DIMENSION(FaultClass.DEGRADED),

    /**
     * A vessel template places more blocks than {@code ContentLimits.maxVesselBlocks}, so building it would cost the
     * server minutes: a capital hull is a build of its own (ADR-0111 D9, D10).
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #414).
     */
    VESSEL_TOO_LARGE(FaultClass.DEGRADED),

    /**
     * A vessel template names a block the running game does not have, which the engine would otherwise build as air and
     * report success (ADR-0111 fact 10).
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #414).
     */
    UNKNOWN_BLOCK(FaultClass.DEGRADED),

    /**
     * A vessel's hull would stand inside, or within 8 m of, a curated block-built object or another vessel's hull: a
     * hull is a rigid body in the world, and one spawned inside a rock would be shoved out of it.
     *
     * <p>Produced by {@code ContentCatalog} admission (Issue #414).
     */
    SITE_OVERLAPS_CONTENT(FaultClass.DEGRADED),

    /**
     * A body's drawn extent (its visual radius, atmosphere and ring) could reach another body's, or a place content is
     * built: the sky would show one planet through another, or a station inside a planet. The look is dropped, so the
     * body is drawn at its true radius, and the refusal names what it would have reached.
     *
     * <p>Produced by {@code VisualClearance} (ADR-0126 D1).
     */
    VISUAL_OVERLAP(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    SpaceFaultCode(FaultClass faultClass) {
        this.faultClass = faultClass;
    }

    /**
     * How a fault carrying this code must be handled.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return faultClass;
    }
}
