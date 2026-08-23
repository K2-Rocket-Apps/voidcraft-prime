package dev.voidcraft.model.atmosphere;

/**
 * Session-stable identity of one sealed compartment on one ship.
 *
 * <p>Ids survive incremental split and merge under the continuity policy the engines share: the
 * largest remnant of a split keeps the id, and the largest constituent of a merge donates its id.
 * They do not survive reload — authored blocks are the persisted truth and the topology is
 * rebuilt from them — so durable consumers (Issue #29's gas state) rebind by anchor cell and
 * volume rather than by this value.
 *
 * @param value the identity, positive; zero is refused so a default-initialised field cannot pass
 *     for a real compartment
 */
public record CompartmentId(long value) {

    public CompartmentId {
        if (value <= 0L) {
            throw new IllegalArgumentException("compartment id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "compartment#" + value;
    }
}
