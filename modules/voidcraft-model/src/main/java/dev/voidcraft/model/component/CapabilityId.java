package dev.voidcraft.model.component;

import java.util.Objects;

/**
 * A capability a component type may declare, expressed as a namespaced id.
 *
 * <p>The registry indexes by capability so a later subsystem can ask "which components on this
 * ship can thrust?" without scanning every record. This issue does not invent those gameplay
 * capabilities: a type that needs one registers it, and a type that does not is not given a
 * speculative stand-in. The only capabilities in this repository at Issue #9 are the
 * non-gameplay fixture ones under {@code voidcraft:test/...}.
 *
 * @param namespace the resource namespace, for example {@code voidcraft}
 * @param path the resource path, for example {@code test/inspectable}
 */
public record CapabilityId(String namespace, String path) {

    public CapabilityId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("capability namespace must not be empty");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("capability path must not be empty");
        }
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
