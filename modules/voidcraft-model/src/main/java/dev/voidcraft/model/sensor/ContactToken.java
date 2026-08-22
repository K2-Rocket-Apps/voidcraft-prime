package dev.voidcraft.model.sensor;

/**
 * The wire identity of one contact, for one observer.
 *
 * <p>A token is a per-observer sequence number, minted when that observer first acquires a
 * contact. It is not derived from the target's {@code ShipKey} and it carries no cross-observer
 * meaning: two observers holding the same hull may end up with the same token value or with
 * different ones, entirely according to the order each of them happened to acquire things. So
 * comparing tokens between clients discloses nothing about whether they are looking at the same
 * ship, and a token can only ever be resolved against the observer that minted it.
 *
 * <p>That is the difference between an opaque identifier and an obfuscated one. Hashing the ship
 * key would have produced a stable per-ship value that any two clients could compare.
 *
 * <p>What a token does disclose, to its own holder, is how many contacts that holder has acquired.
 * That is their own information, and paying for a random identifier to hide it would buy nothing.
 *
 * <p>It lives in {@code voidcraft-model} rather than beside the projection in
 * {@code voidcraft-contract} because the knowledge ledger mints it, and ADR-0002 gives
 * {@code voidcraft-domain} an edge to {@code voidcraft-model} only. A token minted at the
 * replication layer instead would have to be re-minted after every reconnect, which is exactly the
 * correlation a stable opaque token exists to prevent.
 *
 * @param value the token, positive; zero is refused so a default-initialised field cannot pass for
 *     a real contact
 */
public record ContactToken(long value) {

    public ContactToken {
        if (value <= 0L) {
            throw new IllegalArgumentException("contact token must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "contact#" + value;
    }
}
