package dev.voidcraft.model.block;

import java.util.Objects;

/**
 * The identity of a block type, expressed without naming a Minecraft type.
 *
 * <p>This is a namespaced id and nothing more. It carries no hardness, no material class, and no
 * behaviour: the damage material model is Issue #23's and the component capability model is Issue
 * #9's, and putting either here would be the Ship API deciding a gameplay question on their behalf.
 *
 * @param namespace the resource namespace, for example {@code minecraft}
 * @param path the resource path, for example {@code stone}
 */
public record BlockTypeId(String namespace, String path) {

    /** The type of a cell with nothing in it. */
    public static final BlockTypeId AIR = new BlockTypeId("minecraft", "air");

    public BlockTypeId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("block type namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("block type path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
