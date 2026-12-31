package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.adapter.vs.VsEntityDragging;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Who a warp move placed aboard her and is still to be kept there (ADR-0171 Amendment 3): for
 * {@link #TICKS} after a move, a rider found far off her hull is put back where they stood, a few times at most.
 *
 * <p>Only someone the move itself threw off is put back. Two kinds are not, and that is what this class decides:
 * <ul>
 * <li>Whoever the server itself puts off her (overboard on her lane, stranded when she is lost, taken elsewhere) is
 * no longer watched: {@link #putOff} leaves every watch before the move is made. Seen live (2026-12-28, warp-up-late
 * and digwarp): a player who climbed out of her in the corridor fell out of the bubble onto her lane, 8,490 km away,
 * and the same watch read that distance as the jump's throw and put them back aboard.</li>
 * <li>Whoever got off her by their own doing, a dig, a climb or a flight, stays where they went: by distance alone
 * ({@link #thrownOff}). A client cannot move its player before it has accepted the server's placement, and a jump's
 * throw is thousands of kilometres, so nothing but the player puts them within {@link #OWN_WAY_METRES} of her, however
 * soon.</li>
 * </ul>
 *
 * <p>Server thread only.
 *
 * @param <R> what the runtime keeps for each rider (where they stood in her)
 */
final class WarpPlacementWatch<R> {

    /** How long after a move she keeps her riders, server ticks. */
    static final int TICKS = 200;
    /** How many times one rider is put back at most. */
    static final int TRIES = 5;
    /** The fewest ticks between two put-backs of one rider. */
    static final int SPACING = 10;
    /**
     * How far outside her hull a rider can have got of their own accord in the watch, metres: dug or climbed out and
     * flown off. It is the throw's own scale, the distance the client's drag guard takes for a teleport (2 km): the
     * jump's throw (a client dragging them along her teleport) left them 85 km and more away in every run, while
     * sprint-flying in creative covers about 220 m in the whole {@link #TICKS} watch. At 96 m (review, 2026-12-28)
     * a player flying off after the drop-out was put back aboard up to five times.
     */
    static final double OWN_WAY_METRES = VsEntityDragging.TELEPORT_METRES;

    private record Watch<R>(Map<UUID, R> riders, long until, Map<UUID, long[]> tries) { }

    private final Map<ShipKey, Watch<R>> watches = new LinkedHashMap<>();

    /**
     * Whether a rider off her hull was thrown there by the move and is to be put back. Seen live (2026-12-28): a
     * player who dug their way out of her soon after she arrived was put back aboard, twice, 5 and 8 s after the
     * move; and one who climbed 14 m off her in the first second after it, twice.
     *
     * @param outsideMetres how far outside her hull (her blocks' box, in her frame) they are, metres
     * @return false when they can have gone there themselves
     */
    static boolean thrownOff(double outsideMetres) {
        return outsideMetres > OWN_WAY_METRES;
    }

    /**
     * Starts watching those a move has just placed aboard a ship, in place of any watch she had.
     *
     * @param ship the ship
     * @param riders each rider by id
     * @param clock the warp clock now
     */
    void begin(ShipKey ship, Map<UUID, R> riders, long clock) {
        Objects.requireNonNull(ship, "ship");
        if (riders.isEmpty()) {
            watches.remove(ship);
            return;
        }
        watches.put(ship, new Watch<>(new LinkedHashMap<>(riders), clock + TICKS, new HashMap<>()));
    }

    /**
     * Makes a move of the server's own that takes a rider off her (overboard, stranded, taken elsewhere): they leave
     * every watch first, so no watch puts them back aboard afterwards.
     *
     * @param rider the rider
     * @param move the server's move
     * @return whether a watch held them
     */
    boolean putOff(UUID rider, Runnable move) {
        boolean held = leave(rider);
        move.run();
        return held;
    }

    /**
     * A rider no watch is to keep any longer, wherever they are.
     *
     * @param rider the rider
     * @return whether a watch held them
     */
    boolean leave(UUID rider) {
        Objects.requireNonNull(rider, "rider");
        boolean held = false;
        for (Map.Entry<ShipKey, Watch<R>> entry : List.copyOf(watches.entrySet())) {
            Watch<R> watch = entry.getValue();
            if (watch.riders().remove(rider) != null) {
                held = true;
                watch.tries().remove(rider);
                if (watch.riders().isEmpty()) {
                    watches.remove(entry.getKey());
                }
            }
        }
        return held;
    }

    /** Whether any watch keeps this rider. */
    boolean watching(UUID rider) {
        return watches.values().stream().anyMatch(watch -> watch.riders().containsKey(rider));
    }

    /** Stops a ship's watch (her warp ended, she was lost). */
    void end(ShipKey ship) {
        watches.remove(ship);
    }

    /** Whether no ship is watched. */
    boolean isEmpty() {
        return watches.isEmpty();
    }

    /**
     * The ships still watched at {@code clock}; those whose watch has run out are forgotten.
     *
     * @param clock the warp clock now
     * @return the ships watched, in the order their watches began
     */
    List<ShipKey> ships(long clock) {
        watches.values().removeIf(watch -> clock > watch.until());
        return new ArrayList<>(watches.keySet());
    }

    /** The riders a ship's watch keeps, by id. */
    Map<UUID, R> riders(ShipKey ship) {
        Watch<R> watch = watches.get(ship);
        return watch == null ? Map.of() : Map.copyOf(watch.riders());
    }

    /**
     * Whether a watched rider found off her hull is put back now, counting the try when they are.
     *
     * @param ship her key
     * @param rider the rider
     * @param clock the warp clock now
     * @param outsideMetres how far outside her hull they are, metres
     * @return true when they are to be put back aboard now
     */
    boolean putBack(ShipKey ship, UUID rider, long clock, double outsideMetres) {
        Watch<R> watch = watches.get(ship);
        if (watch == null || !watch.riders().containsKey(rider) || clock > watch.until()
                || !thrownOff(outsideMetres)) {
            return false;
        }
        long[] tried = watch.tries().computeIfAbsent(rider, ignored -> new long[] {0, -SPACING});
        if (tried[0] >= TRIES || clock - tried[1] < SPACING) {
            return false;
        }
        tried[0]++;
        tried[1] = clock;
        return true;
    }

    /** How many times a rider has been put back in a ship's watch. */
    int tries(ShipKey ship, UUID rider) {
        Watch<R> watch = watches.get(ship);
        long[] tried = watch == null ? null : watch.tries().get(rider);
        return tried == null ? 0 : (int) tried[0];
    }
}
