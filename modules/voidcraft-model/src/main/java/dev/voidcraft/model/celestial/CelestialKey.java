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

    /**
     * The longest namespace or path a key may have and still reach a client. The sky's wire format
     * carries each part as length-prefixed ASCII under this cap.
     */
    public static final int MAX_REPLICABLE_PART_CHARS = 64;

    /**
     * Whether this key can be sent to a client: both parts printable ASCII (no control character and no
     * DEL) and no longer than {@link #MAX_REPLICABLE_PART_CHARS}. The registry refuses a key that is
     * not, so the refusal happens once at admission rather than on every sky send near it.
     *
     * @return whether the key is replicable
     */
    public boolean isReplicable() {
        return isReplicablePart(namespace) && isReplicablePart(path);
    }

    private static boolean isReplicablePart(String part) {
        if (part.length() > MAX_REPLICABLE_PART_CHARS) {
            return false;
        }
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            // Printable ASCII only. A control character would let a key put forged lines into every log
            // that names it, and has no business on the wire.
            if (c < 0x20 || c >= 0x7f) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
