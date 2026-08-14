package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import java.util.Objects;

/**
 * Stable identity of one power-graph node.
 *
 * <p>Issue #15 should mint this from the component's {@link ComponentKey} so a conduit, generator,
 * or breaker keeps one identity from discovery through topology. The prototype may mint its own
 * values; zero is refused so an uninitialised field cannot pass for a node.
 *
 * @param value the identity, positive
 */
public record PowerNodeId(long value) {

    public PowerNodeId {
        if (value <= 0L) {
            throw new IllegalArgumentException("power node id must be positive, got " + value);
        }
    }

    /**
     * The node id Issue #15 should use for a discovered power component.
     *
     * @param key the component key
     * @return a node id with the same numeric value
     */
    public static PowerNodeId ofComponent(ComponentKey key) {
        Objects.requireNonNull(key, "key");
        return new PowerNodeId(key.value());
    }

    @Override
    public String toString() {
        return "power-node#" + value;
    }
}
