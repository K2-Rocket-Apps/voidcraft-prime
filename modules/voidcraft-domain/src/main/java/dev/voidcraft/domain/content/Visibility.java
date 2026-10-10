package dev.voidcraft.domain.content;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * What the server has decided one player may see (ADR-0109 D9, D11): which hidden objects they have discovered and
 * which ship they are aboard. It is asked <i>before</i> projection, so an entry a player may not see is never built,
 * never sized and never encoded for them.
 *
 * <p>{@link #version} is the number the projector adds to its coalescing key: it moves when this player discovers
 * something, so a discovery is sent at once instead of waiting for the next refresh.
 */
public interface Visibility {

    /** A player who has discovered nothing and is aboard nothing. */
    Visibility NONE = new Visibility() {
        @Override
        public boolean discovered(CelestialKey object) {
            return false;
        }

        @Override
        public Optional<ShipKey> aboard() {
            return Optional.empty();
        }

        @Override
        public long version() {
            return 0L;
        }
    };

    /**
     * @param object a hidden object's key
     * @return whether this player has discovered it
     */
    boolean discovered(CelestialKey object);

    /** @return the ship this player is aboard, which is never projected to them */
    Optional<ShipKey> aboard();

    /** @return a number that moves when this player discovers something, and only then */
    long version();

    /**
     * A live view of one player over the ledger: a discovery made after this is built is seen by the next question.
     *
     * @param ledger the discoveries
     * @param player the player
     * @param aboard the ship the player is aboard, if any
     * @return the view
     */
    static Visibility of(DiscoveryLedger ledger, ActorKey player, Optional<ShipKey> aboard) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(aboard, "aboard");
        return new Visibility() {
            @Override
            public boolean discovered(CelestialKey object) {
                return ledger.discovered(player, object);
            }

            @Override
            public Optional<ShipKey> aboard() {
                return aboard;
            }

            @Override
            public long version() {
                return ledger.visibilityVersion(player);
            }
        };
    }
}
