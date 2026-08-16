package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * The identity of a damage material, expressed without naming a Minecraft type.
 *
 * <p>A material is gameplay data Issue #23 owns. {@link dev.voidcraft.model.block.BlockTypeId}
 * stays a namespaced id; this type is what a catalog maps it to.
 *
 * @param namespace the resource namespace, for example {@code voidcraft}
 * @param path the resource path, for example {@code hull_plate}
 */
public record MaterialId(String namespace, String path) {

    public MaterialId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("material namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("material path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
