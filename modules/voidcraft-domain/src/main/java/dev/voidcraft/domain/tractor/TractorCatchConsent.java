package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Tractor v2's auto catch consent (plan section 3.4, owner's question 5): whether a ship may catch another by herself,
 * with nobody pressing a key. Checked at most once a tick per listed ship, and never for a ship not on the list.
 */
@FunctionalInterface
public interface TractorCatchConsent {

    /** Nothing is caught by itself: the default until the server wires ownership. */
    TractorCatchConsent NONE = (source, target) -> false;

    /**
     * @param source the catching ship
     * @param target the listed ship
     * @return whether the catch may be made
     */
    boolean allowed(ShipKey source, ShipKey target);

    /**
     * The v1 rule ({@link dev.voidcraft.model.tractor.TractorTuning#AUTO_CATCH_OWN_SHIPS_ONLY}): a ship of the same
     * owner, or one whose owner crews the other (ADR-0160); or two ships nobody owns, which are the server's own
     * (a scenario's, a developer spawn's or content's). A player's ship and a server ship never catch each other.
     *
     * @param ownerOf a ship's owner, when she has one
     * @param crews whether a player is a member of a ship's crew
     * @return the rule
     */
    static TractorCatchConsent ofOwners(Function<ShipKey, Optional<UUID>> ownerOf, BiPredicate<ShipKey, UUID> crews) {
        Objects.requireNonNull(ownerOf, "ownerOf");
        Objects.requireNonNull(crews, "crews");
        return (source, target) -> {
            if (source.equals(target)) {
                return false;
            }
            Optional<UUID> sourceOwner = ownerOf.apply(source);
            Optional<UUID> targetOwner = ownerOf.apply(target);
            if (sourceOwner.isEmpty() || targetOwner.isEmpty()) {
                return sourceOwner.isEmpty() && targetOwner.isEmpty();
            }
            return sourceOwner.equals(targetOwner) || crews.test(source, targetOwner.get())
                    || crews.test(target, sourceOwner.get());
        };
    }
}
