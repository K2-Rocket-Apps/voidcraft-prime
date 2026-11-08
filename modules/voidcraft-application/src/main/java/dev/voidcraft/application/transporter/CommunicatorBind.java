package dev.voidcraft.application.transporter;

import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Writes a pairing only after the click has already been allowed. A player who is not permitted, and a player
 * holding someone else's communicator, leave the registry as it was, so the seal on that entry is not rewritten.
 */
public final class CommunicatorBind {

    /** What one allowed click did to the registry. */
    public enum Outcome {
        /** A new pairing was written. */
        CREATED,
        /** The holder's own pairing was repaired. */
        REPAIRED,
        /** Nothing was written: the player is not allowed, or the item names another holder's pairing. */
        NOT_PERMITTED,
        /** Nothing was written: the player is already at the pairing cap, or the id cannot be repaired. */
        UNAVAILABLE
    }

    /**
     * @param outcome which branch ran
     * @param pairing the pairing written, empty when nothing was written
     */
    public record Result(Outcome outcome, Optional<Pairing> pairing) {
        public Result {
            Objects.requireNonNull(outcome, "outcome");
            pairing = Objects.requireNonNull(pairing, "pairing");
        }
    }

    private CommunicatorBind() {
    }

    /**
     * @param registry the pairings
     * @param player the player holding the item
     * @param heldId the id sealed in the item, empty when it is not paired
     * @param home the ship this click is pairing to
     * @param permitted whether this player may pair with {@code home}
     * @return what was written
     */
    public static Result apply(CommunicatorRegistry registry, UUID player, Optional<Long> heldId, ShipKey home,
            boolean permitted) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(heldId, "heldId");
        Objects.requireNonNull(home, "home");
        if (!permitted) {
            return new Result(Outcome.NOT_PERMITTED, Optional.empty());
        }
        if (heldId.isPresent()) {
            Optional<Pairing> existing = registry.find(heldId.get());
            if (existing.isPresent()) {
                if (!existing.get().holder().equals(player)) {
                    return new Result(Outcome.NOT_PERMITTED, Optional.empty());
                }
                Optional<Pairing> repaired = registry.repair(heldId.get(), player, home);
                return repaired.isPresent()
                        ? new Result(Outcome.REPAIRED, repaired)
                        : new Result(Outcome.UNAVAILABLE, Optional.empty());
            }
        }
        Optional<Pairing> created = registry.pair(player, home);
        return created.isPresent()
                ? new Result(Outcome.CREATED, created)
                : new Result(Outcome.UNAVAILABLE, Optional.empty());
    }
}
