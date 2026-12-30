package dev.voidcraft.bootstrap.farhull;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What one player has queued to be sent: an ordinary viewer's levels, or a break-in's. Server thread only. */
abstract class FarHullLane {
    final ArrayDeque<Outgoing> queue = new ArrayDeque<>();
    /** The levels queued now, so a request repeated while one is queued is not queued twice. */
    final Set<String> levels = new HashSet<>();
    /** Shape bytes this player may still be sent; it grows by the budget each tick, so pieces average out. */
    int credit;

    /**
     * The last piece of one level has gone to this player.
     *
     * @param done the level
     * @param tick this tick
     */
    void sent(Outgoing done, long tick) {
    }

    /** One level of one shape, in pieces. */
    static final class Outgoing {
        final String key;
        final long id;
        final int level;
        final List<byte[]> pieces;
        int next;

        Outgoing(String key, long id, int level, List<byte[]> pieces) {
            this.key = key;
            this.id = id;
            this.level = level;
            this.pieces = pieces;
        }
    }
}
