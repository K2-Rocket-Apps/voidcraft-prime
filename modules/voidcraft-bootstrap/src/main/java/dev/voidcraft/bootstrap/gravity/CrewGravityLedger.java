package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.model.space.ModelPoint;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What each player's own client has been told about ADR-0079's artificial gravity, and so what is
 * still to tell it.
 *
 * <p>A state is recorded only once it has gone out. A client still joining cannot receive the
 * channel yet; recording its state anyway would leave the server holding a player their client never
 * heard about, with nothing left to correct it. Unsent, the state is simply offered again at the
 * next evaluation.
 *
 * <p>Fall distance is the one server-side effect of the field, and it is cleared only for a player
 * <i>settled</i> on a deck: held at this evaluation and the one before. A player dropping down a
 * shaft passes through the deck search's few cells in less than one evaluation, so a fall is never
 * forgiven by the tick that happened to catch it.
 *
 * <p>Server-thread confined. Holds one entry per online player at most, pruned every tick.
 */
final class CrewGravityLedger {

    /** How one player's client is reached. */
    interface Wire {

        /**
         * @param payload the state
         * @return true when it went out
         */
        boolean send(CrewGravityPacket.Payload payload);

        /**
         * Tells the player, above their hotbar, that the deck took or let go of them.
         *
         * @param held whether a field now holds them
         */
        void announce(boolean held);
    }

    private final Map<UUID, Long> told = new HashMap<>();
    private final Set<UUID> settled = new HashSet<>();

    /**
     * One evaluation of one player.
     *
     * @param player the player
     * @param holding the engine id of the ship whose field holds them now, empty when none does
     * @param wire their client
     */
    void evaluated(UUID player, Optional<Long> holding, Wire wire) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(holding, "holding");
        Objects.requireNonNull(wire, "wire");
        Long before = told.get(player);
        Long now = holding.orElse(null);
        if (Objects.equals(before, now)) {
            if (now != null) {
                settled.add(player);
            }
            return;
        }
        settled.remove(player);
        if (now != null) {
            if (wire.send(new CrewGravityPacket.Payload(true, now))) {
                told.put(player, now);
                if (before == null) {
                    wire.announce(true);
                }
            }
        } else if (wire.send(CrewGravityPacket.Payload.RELEASED)) {
            told.remove(player);
            wire.announce(false);
        }
    }

    /**
     * The server has just put a player's feet somewhere on a ship (a turbolift arrival).
     *
     * @param player the player
     * @param ship the ship's engine id
     * @param heldAt where their feet were put in her frame, when her field holds them there; empty
     *     when it does not
     * @param wire their client
     */
    void placed(UUID player, long ship, Optional<ModelPoint> heldAt, Wire wire) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(heldAt, "heldAt");
        Objects.requireNonNull(wire, "wire");
        settled.remove(player);
        Long before = told.get(player);
        if (heldAt.isEmpty()) {
            // Moved somewhere no field holds them: a client still carrying a hold would re-board
            // them at the world point the move named, so it is let go now, not at the next
            // evaluation.
            if (before != null && wire.send(CrewGravityPacket.Payload.RELEASED)) {
                told.remove(player);
                wire.announce(false);
            }
            return;
        }
        if (wire.send(new CrewGravityPacket.Payload(true, ship, heldAt))) {
            told.put(player, ship);
            if (before == null) {
                wire.announce(true);
            }
        }
    }

    /**
     * @param player a player
     * @return true when their client has been told a field holds them
     */
    boolean held(UUID player) {
        return told.containsKey(player);
    }

    /**
     * @param player a player
     * @return true when their fall distance is the field's to clear: held at this evaluation and
     *     the one before
     */
    boolean settled(UUID player) {
        return settled.contains(player);
    }

    /**
     * @param player a player
     * @return the ship their client was last told holds them
     */
    Optional<Long> told(UUID player) {
        return Optional.ofNullable(told.get(player));
    }

    /**
     * Forgets everyone not online.
     *
     * @param online the players online now
     */
    void retain(Set<UUID> online) {
        told.keySet().retainAll(online);
        settled.retainAll(online);
    }

    /**
     * Forgets a player who left, so a returning one is told their state afresh.
     *
     * @param player the player
     */
    void forget(UUID player) {
        told.remove(player);
        settled.remove(player);
    }

    /**
     * A position correction already invalidated the client's local hold, but its replacement feet could not be
     * resolved. Forget the old acquisition even when the release channel is unavailable: keeping the same ship
     * recorded would suppress the next acquisition and its server-owned local baseline indefinitely.
     */
    void correctionFailed(UUID player, Wire wire) {
        boolean wasHeld = held(player);
        forget(player);
        if (wasHeld && wire.send(CrewGravityPacket.Payload.RELEASED)) {
            wire.announce(false);
        }
    }
}
