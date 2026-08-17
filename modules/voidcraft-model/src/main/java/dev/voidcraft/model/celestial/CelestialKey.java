package dev.voidcraft.model.celestial;

import java.util.Objects;

/**
 * The identity of a registered celestial object, as a namespaced id and nothing more.
 *
 * <p>Stable across saves, servers, and content updates, which is what makes an orbit's parent
 * reference, a persisted ship location, and a navigation route survive a restart. A generated id
 * would not: the same star would come back under a different number and every reference to it
 * would dangle.
 *
 * <p>The key carries no position, kind, or orbit. Those belong to {@link CelestialBody}, so that
 * renaming a body's data never changes what refers to it.
 *
 * @param namespace the resource namespace, for example {@code voidcraft}
 * @param path the resource path, for example {@code sol/earth}
 */
public record CelestialKey(String namespace, String path) {

    public CelestialKey {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("celestial namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("celestial path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
