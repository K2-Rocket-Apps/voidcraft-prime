package dev.voidcraft.model.ewar;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * The identity a decoy wears so that a crew cannot tell it from a ship.
 *
 * <p>A decoy has to be a contact like any other or it is not a decoy. Every store, index, projector
 * and comparator in the sensor stack is keyed on {@link ShipKey}, and a contact that had to be
 * carried some other way would be a contact with a different shape — different code path, different
 * fields, different bugs, and eventually a client that can tell which of its tracks came down the
 * unusual road. So a decoy gets a key.
 *
 * <p>It gets one from {@link ShipKey#FIRST_RESERVED_VALUE}'s band, which no adapter mints and
 * nothing resolves. That is what makes the deception safe without a single check in the damage
 * path: a round steers at the believed position, arrives, and finds no ship there, because a round
 * damages whatever hull actually occupies the space it reaches rather than whatever it was aimed
 * at. Hit validation is spatial, so a decoy cannot bypass it — there is nothing to bypass.
 *
 * <p>Keys are handed out from one counter in launch order rather than derived from the observer or
 * the tick. A derived key would be a key an observer could predict or, worse, recognise; a counter
 * is opaque, and launch order is already deterministic, so a replay produces the same keys.
 */
public final class DecoyIdentity {

    private DecoyIdentity() {
    }

    /**
     * Whether this key names a decoy rather than a hull.
     *
     * <p>Server-side only. No projection carries it, no payload encodes it, and nothing a client
     * receives could be run through it — {@link ShipKey} is not on {@code voidcraft-contract}'s
     * compile classpath, which is what makes that structural rather than a rule.
     *
     * @param key the key to test
     * @return true when the key was minted by {@link #ofSequence(long)}
     */
    public static boolean isDecoy(ShipKey key) {
        return Objects.requireNonNull(key, "key").reserved();
    }

    /**
     * The decoy key for one position in the launch sequence.
     *
     * @param sequence a launch ordinal, not negative
     * @return the key
     * @throws IllegalArgumentException if the sequence is negative or would leave the band
     */
    public static ShipKey ofSequence(long sequence) {
        if (sequence < 0L) {
            throw new IllegalArgumentException("decoy sequence must not be negative, got " + sequence);
        }
        if (sequence >= Long.MAX_VALUE - ShipKey.FIRST_RESERVED_VALUE) {
            throw new IllegalArgumentException(
                    "decoy sequence " + sequence + " would leave the reserved band");
        }
        return new ShipKey(ShipKey.FIRST_RESERVED_VALUE + sequence);
    }
}
