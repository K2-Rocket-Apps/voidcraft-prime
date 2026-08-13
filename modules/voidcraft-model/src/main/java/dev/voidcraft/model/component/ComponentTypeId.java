package dev.voidcraft.model.component;

import java.util.Objects;

/**
 * The identity of a component type, expressed as a namespaced id and nothing more.
 *
 * <p>This is not a closed enum of gameplay systems. Thrusters, conduits, emitters, and weapons
 * each arrive with the issue that implements them; they register a type here rather than finding
 * a placeholder already waiting. A type carries no health, no power draw, and no behaviour — those
 * belong to the descriptor and to the owning subsystem's own schema.
 *
 * @param namespace the resource namespace, for example {@code voidcraft}
 * @param path the resource path, for example {@code test/probe}
 */
public record ComponentTypeId(String namespace, String path) {

    public ComponentTypeId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("component type namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("component type path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
