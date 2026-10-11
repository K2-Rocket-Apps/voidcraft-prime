package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * What one kind of content object is, as content data states it (ADR-0109 D3).
 *
 * <p>A type is data, not code: a new category of asteroid is a new type in a pack, validated here,
 * with no change to the server. Its bounds exist so that a block-built object always fits the
 * dimension's slab and a client is never told about something it could not draw.
 *
 * @param key the type's identity, which distributions and curated objects name
 * @param contentClass what the objects are
 * @param minRadiusMetres the smallest radius an object of this type gets
 * @param maxRadiusMetres the largest radius an object of this type gets
 * @param appearance how a client draws one from afar
 * @param individualRangeMetres how near an observer must be to be told about one individually; farther
 *     away its region's aggregate stands in
 * @param activationRangeMetres how near a player must be to an object's edge to activate it, when this
 *     type overrides the configured default (ADR-0109 D6); empty for the default
 */
public record ContentType(
        CelestialKey key,
        ContentClass contentClass,
        long minRadiusMetres,
        long maxRadiusMetres,
        SkyAppearance appearance,
        long individualRangeMetres,
        OptionalLong activationRangeMetres) {

    /**
     * The largest radius a type may name in any generation's band: the largest band's ceiling. A world's own band
     * may allow less (generation 1: 128), which {@code ContentCatalog} enforces at admission, because a type that
     * fits one band is not thereby legal in another.
     */
    public static final long MAX_RADIUS_METRES = SlabBand.G2.maxObjectRadiusMetres();

    /** The shortest individual range a type may name. */
    public static final long MIN_INDIVIDUAL_RANGE_METRES = 64;

    /** The longest individual range a type may name. */
    public static final long MAX_INDIVIDUAL_RANGE_METRES = 20_000;

    /** The longest activation range a type may name: ADR-0109 D6's 512 m. */
    public static final long MAX_ACTIVATION_RANGE_METRES = ContentLimits.CEILING_ACTIVATION_RANGE_METRES;

    public ContentType {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(contentClass, "contentClass");
        Objects.requireNonNull(appearance, "appearance");
        Objects.requireNonNull(activationRangeMetres, "activationRangeMetres");
        if (contentClass == ContentClass.VESSEL) {
            throw new IllegalArgumentException("a vessel is declared under \"vessels\", not as a type");
        }
        if (minRadiusMetres < 1 || maxRadiusMetres < minRadiusMetres || maxRadiusMetres > MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("radius must satisfy 1 <= min <= max <= " + MAX_RADIUS_METRES
                    + ", got " + minRadiusMetres + ".." + maxRadiusMetres);
        }
        if (minRadiusMetres < contentClass.minimumRadiusMetres()) {
            throw new IllegalArgumentException("a " + contentClass.name().toLowerCase(Locale.ROOT)
                    + " needs a radius of at least " + contentClass.minimumRadiusMetres() + " m, got a minimum of "
                    + minRadiusMetres);
        }
        if (individualRangeMetres < MIN_INDIVIDUAL_RANGE_METRES
                || individualRangeMetres > MAX_INDIVIDUAL_RANGE_METRES) {
            throw new IllegalArgumentException("individualRangeMetres must be in [" + MIN_INDIVIDUAL_RANGE_METRES
                    + ", " + MAX_INDIVIDUAL_RANGE_METRES + "], got " + individualRangeMetres);
        }
        if (activationRangeMetres.isPresent() && (activationRangeMetres.getAsLong() < 1
                || activationRangeMetres.getAsLong() > MAX_ACTIVATION_RANGE_METRES)) {
            throw new IllegalArgumentException("activationRangeMetres must be in [1, " + MAX_ACTIVATION_RANGE_METRES
                    + "], got " + activationRangeMetres.getAsLong());
        }
    }
}
