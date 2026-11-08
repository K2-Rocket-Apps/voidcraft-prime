package dev.voidcraft.application.transporter;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether a communicator may be paired at a core, from facts the server has already measured.
 *
 * <p>This is deliberately not hull-field occupancy. Occupancy waits for compartment classification and several
 * agreeing samples, which refused a player who was already standing at a core on a new or just-loaded ship. The
 * caller supplies the live ship that carries the player, whether the clicked block is a core on an active ship, and
 * whether the player's eye is within reach of that core's <em>world</em> position. Compartment publication is not an
 * input, so it cannot delay the answer.
 *
 * <p>A missing ship, a ship whose frame is not ready, and a player who is not allowed to pair are different answers.
 * None of them is turned into a success.
 */
public final class CommunicatorPairingGate {

    /**
     * Why pairing is refused. {@link #NOT_PERMITTED} is the crew check; the others are about the interaction itself.
     */
    public enum Refusal {
        /** The block is not a transporter core. */
        INVALID_INTERACTION("voidcraft.transporter.communicator.invalid"),
        /** The block is on a ship that is not active, or its frame cannot be read yet. */
        SHIP_UNAVAILABLE("voidcraft.transporter.communicator.ship_unavailable"),
        /** The block is not on a ship at all. */
        SHIP_UNREGISTERED("voidcraft.transporter.communicator.ship_unregistered"),
        /** The eye is farther from the core's world position than a real interaction reaches. */
        OUT_OF_REACH("voidcraft.transporter.communicator.out_of_reach"),
        /** The player is not carried by the ship that owns the core. */
        NOT_ABOARD("voidcraft.transporter.communicator.not_aboard"),
        /** The player is at the core and is not allowed to pair with this ship. */
        NOT_PERMITTED("voidcraft.transporter.communicator.not_permitted");

        private final String translationKey;

        Refusal(String translationKey) {
            this.translationKey = translationKey;
        }

        /** @return the client's translation key */
        public String translationKey() {
            return translationKey;
        }
    }

    /**
     * What the server measured for one click. Ship keys are the server's, never a value read from the item.
     *
     * @param core whether the clicked block is a transporter core
     * @param shipyard whether that block lies in a shipyard chunk
     * @param activeShip the active ship that owns the block, or empty
     * @param frameReady whether that ship's frame could be read, so the core's world position is known
     * @param withinReach whether the eye is within reach of the core's world position
     * @param carrying the active ship carrying the player, or empty
     * @param permitted whether the crew rule allows this player to pair with {@code activeShip}
     */
    public record Input(
            boolean core,
            boolean shipyard,
            Optional<ShipKey> activeShip,
            boolean frameReady,
            boolean withinReach,
            Optional<ShipKey> carrying,
            boolean permitted) {

        public Input {
            activeShip = Objects.requireNonNull(activeShip, "activeShip");
            carrying = Objects.requireNonNull(carrying, "carrying");
        }
    }

    private CommunicatorPairingGate() {
    }

    /**
     * @param input the server's measurements for this click
     * @return why pairing is refused, or empty when it may proceed to the registry
     */
    public static Optional<Refusal> refusal(Input input) {
        Objects.requireNonNull(input, "input");
        if (!input.core()) {
            return Optional.of(Refusal.INVALID_INTERACTION);
        }
        if (input.activeShip().isEmpty()) {
            return Optional.of(input.shipyard() ? Refusal.SHIP_UNAVAILABLE : Refusal.SHIP_UNREGISTERED);
        }
        if (!input.frameReady()) {
            return Optional.of(Refusal.SHIP_UNAVAILABLE);
        }
        if (!input.withinReach()) {
            return Optional.of(Refusal.OUT_OF_REACH);
        }
        if (!input.carrying().equals(input.activeShip())) {
            return Optional.of(Refusal.NOT_ABOARD);
        }
        if (!input.permitted()) {
            return Optional.of(Refusal.NOT_PERMITTED);
        }
        return Optional.empty();
    }
}
