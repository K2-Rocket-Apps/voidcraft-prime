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
     * ADR-0182 Amendment 2: their client does not listen on {@code voidcraft:far_hull_blocks} (an older client, or
     * one without the channel): nothing more of blocks is queued for them, and they keep the far hull.
     */
    boolean blocksDeaf;

    /**
     * The last piece of one level, or of one hull's blocks, has gone to this player.
     *
     * @param done the level
     * @param tick this tick
     */
    void sent(Outgoing done, long tick) {
    }

    /**
     * Their client stopped listening on the shape channel and everything queued was dropped: whatever the lane
     * remembers as queued or sent is to be queued again.
     */
    void lost() {
    }

    /**
     * Their client does not listen on the blocks channel: every block piece queued is dropped, and none is queued
     * again. Their far hull's levels go on as before.
     *
     * @param tick this tick
     */
    void deafToBlocks(long tick) {
        blocksDeaf = true;
        queue.removeIf(each -> each.blocks);
    }

    /** Where a lane's pieces go. */
    @FunctionalInterface
    interface Sink {
        /**
         * @param piece what the bytes are of
         * @param bytes one piece
         * @return whether the client listens on that piece's channel: false sends nothing
         */
        boolean send(Outgoing piece, byte[] bytes);
    }

    /**
     * Sends the pieces at the head of a lane while the player's credit and the tick's total allow: credit, not a hard
     * per-tick cap, so a piece larger than one tick's budget still goes. The first piece of a tick always fits the
     * total, however low the operator set it.
     *
     * @param lane the queue
     * @param credit whose credit pays: the player's one lane, their viewer's when they have one
     * @param spentBefore bytes already sent this tick, to every player
     * @param total the tick's total for everyone
     * @param tick this tick
     * @param sink where the pieces go
     * @return the bytes sent, or -1 when the client stopped listening on the shape channel and the lane was emptied
     */
    static int drain(FarHullLane lane, FarHullLane credit, int spentBefore, int total, long tick, Sink sink) {
        int spent = 0;
        while (!lane.queue.isEmpty()) {
            Outgoing next = lane.queue.peek();
            byte[] piece = next.pieces.get(next.next);
            int all = spentBefore + spent;
            if (piece.length > credit.credit || (all > 0 && all + piece.length > total)) {
                break;
            }
            if (!sink.send(next, piece)) {
                if (next.blocks) {
                    lane.deafToBlocks(tick);
                    continue;
                }
                lane.queue.clear();
                lane.levels.clear();
                lane.lost();
                return -1;
            }
            credit.credit -= piece.length;
            spent += piece.length;
            if (++next.next == next.pieces.size()) {
                lane.levels.remove(lane.queue.poll().key);
                lane.sent(next, tick);
            }
        }
        return spent;
    }

    /** One level of one shape, or one hull's blocks, in pieces. */
    static final class Outgoing {
        final String key;
        final long id;
        final int level;
        final List<byte[]> pieces;
        /** Whether these are her blocks ({@code voidcraft:far_hull_blocks}), not a level of her far hull. */
        final boolean blocks;
        int next;

        Outgoing(String key, long id, int level, List<byte[]> pieces) {
            this(key, id, level, pieces, false);
        }

        Outgoing(String key, long id, int level, List<byte[]> pieces, boolean blocks) {
            this.key = key;
            this.id = id;
            this.level = level;
            this.pieces = pieces;
            this.blocks = blocks;
        }
    }
}
