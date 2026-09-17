package dev.voidcraft.model.ship;

/**
 * Voidcraft's stable identity for one ship.
 *
 * <p>ADR-0005 observed that Valkyrien Skies ship ids stayed stable across free fall, force, player
 * departure, disconnect, reconnect, and a server restart, and concluded that Voidcraft may key
 * per-ship state on them <i>behind the adapter</i>. This type is that key: the adapter mints it and
 * owns the mapping, so a release that changes Valkyrien Skies' identity scheme is one adapter's
 * problem rather than every subsystem's. ADR-0008 persists the mapping, through {@code
 * dev.voidcraft.persistence.identity.ShipIdentityRegistry} and a {@code
 * dev.voidcraft.persistence.identity.ShipIdentityStore}.
 *
 * <p>It is deliberately not a client-facing identifier. What a client sees is a per-observer opaque
 * token in {@code voidcraft-contract}, so possession of a wire value grants nothing.
 *
 * <p>Values at or above {@link #FIRST_RESERVED_VALUE} are reserved. They are still well-formed
 * keys and every subsystem keyed on a {@code ShipKey} handles them exactly as it handles any other
 * — that is the point — but no adapter ever mints one for a hull the engine knows about, so a
 * reserved key resolves to no ship, has no truth, no components and no chunks. Sensor knowledge
 * uses that band for a contact the crew believes in that is not a ship; see {@code
 * dev.voidcraft.model.ewar.DecoyIdentity}. {@code ShipIdentityRegistry} refuses to mint into it, so
 * the two allocations cannot meet.
 *
 * @param value the identity, positive; zero is refused so a default-initialised field cannot pass
 *     for a real ship
 */
public record ShipKey(long value) {

    /**
     * The first value no adapter will ever mint for a real hull.
     *
     * <p>Real keys come from a counter that starts low and increments once per hull ever seen, so
     * the band is unreachable by allocation rather than merely unlikely: a server would have to
     * have minted four quintillion ships to collide with it, and the registry refuses to try.
     */
    public static final long FIRST_RESERVED_VALUE = 1L << 62;

    public ShipKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("ship key must be positive, got " + value);
        }
    }

    /**
     * Whether this key is in the reserved band, and therefore names no hull the engine knows.
     *
     * @return true when nothing will ever resolve this key to a ship
     */
    public boolean reserved() {
        return value >= FIRST_RESERVED_VALUE;
    }

    @Override
    public String toString() {
        return "ship#" + value;
    }
}
