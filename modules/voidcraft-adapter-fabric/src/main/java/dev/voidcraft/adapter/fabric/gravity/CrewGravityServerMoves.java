package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #513: the one place the server's moves of a player are heard, for ADR-0079's gravity.
 *
 * <p>A client holding a player in a ship's frame drops that hold when the server moves them and boards
 * again from the world point it was sent. That point was hers on the server's tick, read back through the
 * client's older view of her transform, so under way it boarded them her speed times the lag away from where
 * the server put them, or nowhere over her deck. So after each such move the composition root tells the
 * client the point in her own frame as well, exactly as a turbolift's arrival does.
 *
 * <p>It also answers whether the field holds a player, for the movement handler: the server places a held player
 * where her current transform puts the feet their client reported, ahead of the world position that client sends by
 * her motion over the round trip, so the height difference vanilla reads from each movement packet is her climb, not a
 * fall. A held player never takes fall damage (ADR-0079); the handler skips its fall check for them.
 *
 * <p>Server-thread confined: set once at server start, cleared at stop.
 */
public final class CrewGravityServerMoves {

    private static volatile Consumer<ServerPlayer> listener = player -> { };
    private static volatile Predicate<ServerPlayer> held = player -> false;

    private CrewGravityServerMoves() {
    }

    /** @param moves what to do after the server has moved a player and told their client so */
    public static void listen(Consumer<ServerPlayer> moves) {
        listener = Objects.requireNonNull(moves, "moves");
    }

    /** @param holds whether a field holds a player to a deck */
    public static void heldBy(Predicate<ServerPlayer> holds) {
        held = Objects.requireNonNull(holds, "holds");
    }

    /** Forgets the listener, at server stop. */
    public static void clear() {
        listener = player -> { };
        held = player -> false;
    }

    /**
     * @param player a player
     * @return whether a field holds them to a deck
     */
    public static boolean holds(ServerPlayer player) {
        return player != null && held.test(player);
    }

    /**
     * Called by the packet listener after it sent a player a position packet.
     *
     * @param player the player moved
     */
    public static void moved(ServerPlayer player) {
        if (player != null) {
            listener.accept(player);
        }
    }
}
