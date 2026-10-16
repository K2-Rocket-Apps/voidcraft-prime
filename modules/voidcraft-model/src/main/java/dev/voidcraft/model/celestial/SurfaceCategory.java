package dev.voidcraft.model.celestial;

import java.util.Locale;
import java.util.Optional;

/**
 * What a body's surface is made of, for drawing it (Issue #40's initial categories; ADR-0126).
 *
 * <p>A category names a look, never a gameplay property: nothing about atmosphere, gravity or
 * landing follows from it. The client turns a category and a seed hashed from the body's key into
 * a face texture, so one category gives every body that uses it its own map.
 *
 * <p><b>Ordinals are on the wire</b> ({@code SkyProjectionCodec}). Append only.
 */
public enum SurfaceCategory {
    /** Oceans, green and brown continents, ice caps. */
    TERRAN,
    /** Dunes and dry basins. */
    DESERT,
    /** Ice sheets and pale cracked plains. */
    FROZEN,
    /** Dark basalt with glowing fissures. */
    VOLCANIC,
    /** Almost all water with small islands. */
    OCEANIC,
    /** Grey cratered rock: most moons. */
    BARREN,
    /** Sickly yellow-green crust, scorched. */
    IRRADIATED,
    /** Banded clouds with storms; no solid surface is implied. */
    GAS_GIANT,
    /** A star's photosphere: drawn as emitted light, not lit. */
    STELLAR;

    /** @return the identifier content data uses */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param id a content identifier such as {@code "gas_giant"}
     * @return the category, or empty when the identifier names none
     */
    public static Optional<SurfaceCategory> fromId(String id) {
        for (SurfaceCategory category : values()) {
            if (category.id().equals(id)) {
                return Optional.of(category);
            }
        }
        return Optional.empty();
    }

    /**
     * @param kind what the body is
     * @return the category a body of that kind is drawn with when content names none
     */
    public static SurfaceCategory defaultFor(CelestialKind kind) {
        return switch (kind) {
            case STAR -> STELLAR;
            case PLANET -> TERRAN;
            default -> BARREN;
        };
    }
}
