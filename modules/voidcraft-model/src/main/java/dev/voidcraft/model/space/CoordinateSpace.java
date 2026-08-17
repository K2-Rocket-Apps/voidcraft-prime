package dev.voidcraft.model.space;

/**
 * The coordinate spaces ADR-0006 approves.
 *
 * <p>Every spatial value in the Voidcraft Ship API names its space in its own type. This enum
 * exists so a value can report that space uniformly, and so the one space with no server-side
 * value type is declared rather than merely missing.
 */
public enum CoordinateSpace {

    /**
     * Absolute coordinates in a Minecraft dimension, metres, doubles. Right-handed with +Y up.
     * A world coordinate is meaningless without the {@link DimensionKey} it belongs to.
     */
    WORLD(false),

    /**
     * Ship-local continuous coordinates, metres, doubles. This is the space a ship's blocks are
     * authored in — Valkyrien Skies calls it the shipyard, and its transform API calls it model.
     * Axes are the ship's own; the origin is arbitrary and fixed for the ship's lifetime.
     */
    MODEL(false),

    /**
     * Offsets from the rigid body's origin, metres, doubles, sharing the {@link #MODEL} axes.
     * The body origin is the model point the ship's transform is anchored at. ADR-0006 does not
     * assume it is the centre of mass; the centre of mass is reported separately.
     */
    BODY(false),

    /**
     * Ship-local integer block coordinates. A cell's continuous extent is the unit cube from its
     * corner, so its centre sits half a metre along each axis.
     */
    BLOCK(false),

    /**
     * Client render space. Declared so that "which space is this in?" always has an answer, and
     * deliberately given no server-side value type: render transforms belong to the client
     * Valkyrien Skies adapter and never cross the authoritative Ship API.
     */
    RENDER(true),

    /**
     * Celestial registry space, exact whole metres, {@code long}. Right-handed with +Y up on the
     * same axis convention as {@link #WORLD}, and an origin fixed at the registry's reference
     * point for the local volume.
     *
     * <p>Added by ADR-0025, which extends ADR-0006 D2's five spaces to six. It exists because
     * astronomical distances do not fit in a Minecraft dimension and must not be approximated in
     * a {@code double} that loses metre resolution above 2<sup>53</sup>: the registry is data
     * about where things are, not a place anything is simulated. No Ship API port accepts or
     * returns a value in this space; {@code SystemDescriptor} is the only conversion into
     * {@link #WORLD}, and it is a lossy, scaled, explicitly named one.
     */
    CELESTIAL(false);

    private final boolean clientOnly;

    CoordinateSpace(boolean clientOnly) {
        this.clientOnly = clientOnly;
    }

    /**
     * Whether this space exists only on the client. No Ship API port accepts or returns a value in
     * a client-only space; {@code ShipApiSurfaceTest} asserts it.
     *
     * @return true when the space is client presentation only
     */
    public boolean isClientOnly() {
        return clientOnly;
    }
}
