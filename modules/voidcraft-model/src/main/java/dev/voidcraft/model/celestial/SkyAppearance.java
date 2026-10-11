package dev.voidcraft.model.celestial;

import java.util.Optional;

/**
 * Which look a client gives a projected object (ADR-0109 D5).
 *
 * <p>Appearance is chosen by content data and travels as one byte, so a data-driven body needs no
 * client-side lookup keyed by its name, and the registry's persisted bodies need no new field: the
 * server holds a table from key to appearance and falls back to {@link #defaultFor}.
 *
 * <p>The ids are what a content file writes. <b>Append-only:</b> the ordinal is written to the sky
 * wire, so reordering or removing a constant would repaint every sky for a client of another build.
 */
public enum SkyAppearance {

    /** No particular look: the client's neutral colour. */
    DEFAULT("default"),

    /** A yellow-white star. */
    STAR_YELLOW("star_yellow"),

    /** A grey rocky world. */
    ROCKY_GREY("rocky_grey"),

    /** A red rocky world. */
    ROCKY_RED("rocky_red"),

    /** A pale, cloud-wrapped world. */
    CLOUDY_PALE("cloudy_pale"),

    /** A blue ocean world. */
    OCEAN_BLUE("ocean_blue"),

    /** A tan gas giant. */
    GAS_TAN("gas_tan"),

    /** A pale icy world. */
    ICE_PALE("ice_pale"),

    /** A dark rock, the look of an individual asteroid. */
    ROCK_DARK("rock_dark"),

    /** Grey dust, the look of a whole asteroid region seen from afar. */
    DUST_GREY("dust_grey"),

    /** Cool steel, the look of a working station. */
    STATION_STEEL("station_steel"),

    /** Rust and soot, the look of a derelict. */
    DERELICT_RUST("derelict_rust"),

    /** A violet glow, the look of an ion current a player has discovered. */
    ION_CURRENT("ion_current"),

    /** Pale hull plating, the look of a tracked ship. */
    VESSEL_HULL("vessel_hull");

    private final String id;

    SkyAppearance(String id) {
        this.id = id;
    }

    /** @return the id a content file writes for this look */
    public String id() {
        return id;
    }

    /**
     * Look an appearance up by its content-file id.
     *
     * @param id the id, case sensitive
     * @return the appearance, or empty when no appearance has that id
     */
    public static Optional<SkyAppearance> fromId(String id) {
        for (SkyAppearance appearance : values()) {
            if (appearance.id.equals(id)) {
                return Optional.of(appearance);
            }
        }
        return Optional.empty();
    }

    /**
     * The look a kind has when content data names none.
     *
     * @param kind what the object is
     * @return its default appearance, never null
     */
    public static SkyAppearance defaultFor(CelestialKind kind) {
        return switch (kind) {
            case STAR -> STAR_YELLOW;
            case PLANET, MOON -> ROCKY_GREY;
            case FIELD -> DUST_GREY;
            case ASTEROID -> ROCK_DARK;
            case STATION -> STATION_STEEL;
            case DERELICT -> DERELICT_RUST;
            case ANOMALY -> ION_CURRENT;
            case VESSEL -> VESSEL_HULL;
            case WAYPOINT -> DEFAULT;
        };
    }
}
