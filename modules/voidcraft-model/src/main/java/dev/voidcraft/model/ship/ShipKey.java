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
 * @param value the identity, positive; zero is refused so a default-initialised field cannot pass
 *     for a real ship
 */
public record ShipKey(long value) {

    public ShipKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("ship key must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "ship#" + value;
    }
}
