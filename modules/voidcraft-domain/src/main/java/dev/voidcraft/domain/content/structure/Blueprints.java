package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;
import java.util.Objects;

/**
 * The one place a content class becomes a blueprint (ADR-0109 D7).
 *
 * <p>The design is a function of the class, the object's key, its seed and its radius: the key joins the
 * seed so that two objects that were somehow given one seed still differ, and so that the same seed under
 * another key is another object. A restart gives the same key, seed and radius from the durable record, so
 * it gives the same blueprint.
 */
public final class Blueprints {

    private Blueprints() {
    }

    /**
     * @param contentClass what the object is
     * @param key the object's key
     * @param seed the object's seed
     * @param radiusMetres the radius it is built at: at least the class's minimum, at most 128
     * @return its blueprint
     * @throws IllegalArgumentException when the radius is out of range for the class
     */
    public static StructureBlueprint of(ContentClass contentClass, CelestialKey key, long seed, long radiusMetres) {
        Objects.requireNonNull(contentClass, "contentClass");
        Objects.requireNonNull(key, "key");
        if (radiusMetres < contentClass.minimumRadiusMetres() || radiusMetres > ContentType.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("a " + contentClass + " is built at a radius of "
                    + contentClass.minimumRadiusMetres() + " to " + ContentType.MAX_RADIUS_METRES + " m, got "
                    + radiusMetres);
        }
        long designSeed = ContentRandom.mix(seed ^ ContentRandom.fnv1a(key.toString()));
        return switch (contentClass) {
            case ASTEROID -> new RockBlueprint(designSeed, radiusMetres);
            case STATION -> new StationBlueprint(designSeed, radiusMetres);
            case DERELICT -> new DerelictBlueprint(designSeed, radiusMetres);
        };
    }
}
