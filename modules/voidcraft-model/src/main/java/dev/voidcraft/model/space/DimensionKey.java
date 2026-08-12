package dev.voidcraft.model.space;

import java.util.Objects;

/**
 * The identity of a Minecraft dimension, expressed without naming a Minecraft type.
 *
 * <p>ADR-0002 makes the dimension part of a ship's identity snapshot: a change forces
 * {@code RECONCILING} and bumps the epoch. A {@link WorldPoint} is meaningless without one, so
 * every world-space query carries it.
 *
 * @param namespace the resource namespace, for example {@code minecraft}
 * @param path the resource path, for example {@code overworld}
 */
public record DimensionKey(String namespace, String path) {

    public DimensionKey {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("dimension namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("dimension path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
