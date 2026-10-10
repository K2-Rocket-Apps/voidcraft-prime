package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentClass;

/**
 * Makes the blueprint an object is built to. Production passes {@code Blueprints::of}; a test passes a factory
 * that fails, to show that one object that cannot be made never stops the others.
 */
@FunctionalInterface
public interface BlueprintFactory {

    /**
     * @param contentClass what the object is
     * @param key the object's key
     * @param seed the object's seed
     * @param radiusMetres the radius it is built at
     * @return its blueprint
     * @throws RuntimeException when it cannot be made
     */
    StructureBlueprint make(ContentClass contentClass, CelestialKey key, long seed, long radiusMetres);
}
