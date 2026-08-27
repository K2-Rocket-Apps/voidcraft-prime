package dev.voidcraft.model.repair;

import java.util.Objects;

/** A namespaced tool identity consumed only by server-side inventory validation. */
public record RepairToolId(String namespace, String path) {

    public RepairToolId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isBlank() || path.isBlank()) {
            throw new IllegalArgumentException("repair tool namespace and path must be nonblank");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
