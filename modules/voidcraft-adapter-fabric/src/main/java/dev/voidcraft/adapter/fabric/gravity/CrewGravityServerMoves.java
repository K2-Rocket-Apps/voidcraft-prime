package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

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
 * <p>And where a player a ship carries is now. The handler answers some movement packets with a move back to where the
 * packet before it had them, and she has flown on since.
 *
 * <p>Server-thread confined: set once at server start, cleared at stop.
 */
public final class CrewGravityServerMoves {

    private static volatile BiConsumer<ServerPlayer, Boolean> listener = (player, correction) -> { };
    private static ServerPlayer catchingUp;
    private static volatile Predicate<ServerPlayer> held = player -> false;
    private static volatile Function<ServerPlayer, Optional<Vec3>> standing = player -> Optional.empty();

    private CrewGravityServerMoves() {
    }

    /** @param moves what to do after a position is sent, with whether it corrects movement or login */
    public static void listen(BiConsumer<ServerPlayer, Boolean> moves) {
        listener = Objects.requireNonNull(moves, "moves");
    }

    /** Sends gravity's login correction on the server thread, leaving any deferred warp placement due. */
    public static void catchUp(ServerPlayer player, Runnable send) {
        ServerPlayer outer = catchingUp;
        catchingUp = Objects.requireNonNull(player, "player");
        try {
            send.run();
        } finally {
            catchingUp = outer;
        }
    }

    /** @param holds whether a field holds a player to a deck */
    public static void heldBy(Predicate<ServerPlayer> holds) {
        held = Objects.requireNonNull(holds, "holds");
    }

    /** @param place where in the world a ship has a player it carries, empty when the server does not know */
    public static void standingAt(Function<ServerPlayer, Optional<Vec3>> place) {
        standing = Objects.requireNonNull(place, "place");
    }

    /** Forgets the listener, at server stop. */
    public static void clear() {
        listener = (player, correction) -> { };
        held = player -> false;
        standing = player -> Optional.empty();
    }

    /**
     * @param player a player
     * @return whether a field holds them to a deck
     */
    public static boolean holds(ServerPlayer player) {
        return player != null && held.test(player);
    }

    /**
     * @param player a player
     * @return where in the world their ship has them now, empty when none carries them
     */
    public static Optional<Vec3> standing(ServerPlayer player) {
        return player == null ? Optional.empty() : standing.apply(player);
    }

    /**
     * Called by the packet listener after it sent a player a position packet.
     *
     * @param player the player moved
     * @param correction whether this is a reply to client movement
     */
    public static void moved(ServerPlayer player, boolean correction) {
        if (player != null) {
            listener.accept(player, correction || player == catchingUp);
        }
    }
}
