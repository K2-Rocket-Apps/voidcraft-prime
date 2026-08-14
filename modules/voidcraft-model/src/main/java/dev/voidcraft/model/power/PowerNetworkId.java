package dev.voidcraft.model.power;

/**
 * Session-stable identity of one connected conducting component of a power graph.
 *
 * <p>IDs survive incremental split and merge of a live graph so diagnostics and the later
 * allocation solver can name a network without scanning it. They are not a persistence key: a
 * reload rebuilds them from nodes and edges. Node ids are the durable identity.
 *
 * @param value the identity, positive
 */
public record PowerNetworkId(long value) {

    public PowerNetworkId {
        if (value <= 0L) {
            throw new IllegalArgumentException("power network id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "power-net#" + value;
    }
}
