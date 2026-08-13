package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import java.util.Objects;

/**
 * The server-authority gate in front of the component registry.
 *
 * <p>There is no client-trusted component path. A CLIENT origin is refused whether or not the
 * named key exists. SERVER origin is allowed through to the registry, which still applies its own
 * duplicate, wrong-ship, stale-revision, and extension checks.
 */
public final class ComponentCommandAuthority {

    /**
     * Whether this origin may mutate the registry.
     *
     * @param origin where the command came from
     * @return true only for {@link ComponentCommandOrigin#SERVER}
     */
    public boolean allowsMutation(ComponentCommandOrigin origin) {
        Objects.requireNonNull(origin, "origin");
        return origin == ComponentCommandOrigin.SERVER;
    }

    /**
     * Whether this origin may mutate the named component.
     *
     * <p>The key is accepted as an argument so a spoofed-id call has a real argument to pass. It
     * is not consulted: possession of a {@link ComponentKey} does not grant authority.
     *
     * @param origin where the command came from
     * @param key the component the caller named
     * @return true only for {@link ComponentCommandOrigin#SERVER}
     */
    public boolean allowsMutation(ComponentCommandOrigin origin, ComponentKey key) {
        Objects.requireNonNull(key, "key");
        return allowsMutation(origin);
    }
}
