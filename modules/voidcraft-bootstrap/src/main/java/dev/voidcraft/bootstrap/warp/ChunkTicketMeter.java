package dev.voidcraft.bootstrap.warp;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;

/**
 * The warp's chunk tickets, counted by how many preparations hold each, and put down and taken up only a few a tick
 * (the Cosco hang, 2026-12-29: the chunk system schedules every chunk a ticket change reaches in the tick it is made,
 * so a thousand tickets at once is a tick of seconds). A chunk is prepared only once its ticket is down; what waits
 * for it waits before she is moved, never after.
 */
final class ChunkTicketMeter {

    /** Where the tickets go: the level's chunk source on a server, a list in a test. */
    interface Tickets {
        void add(ChunkPos pos);

        void remove(ChunkPos pos);
    }

    private final Map<ChunkPos, Integer> holders = new HashMap<>();
    private final LinkedHashSet<ChunkPos> placing = new LinkedHashSet<>();
    private final Set<ChunkPos> placed = new HashSet<>();
    private final ArrayDeque<ChunkPos> releasing = new ArrayDeque<>();

    /** Holds these chunks for one more preparation; those not yet ticketed wait their turn in {@link #pump}. */
    void hold(Collection<ChunkPos> chunks) {
        for (ChunkPos pos : chunks) {
            if (holders.merge(pos, 1, Integer::sum) == 1 && !placed.contains(pos)) {
                placing.add(pos);
            }
        }
    }

    /** Lets go of these chunks for one preparation; a ticket no preparation holds is taken up in {@link #pump}. */
    void release(Collection<ChunkPos> chunks) {
        releasing.addAll(chunks);
    }

    /**
     * Once a tick: lets go of at most {@code releases} chunks, then puts down at most {@code places} tickets.
     *
     * @return the tickets put down
     */
    int pump(Tickets tickets, int places, int releases) {
        Objects.requireNonNull(tickets, "tickets");
        for (int i = 0; i < releases && !releasing.isEmpty(); i++) {
            ChunkPos pos = releasing.poll();
            Integer held = holders.get(pos);
            if (held == null) {
                continue;
            }
            if (held > 1) {
                holders.put(pos, held - 1);
                continue;
            }
            holders.remove(pos);
            if (!placing.remove(pos) && placed.remove(pos)) {
                tickets.remove(pos);
            }
        }
        int put = 0;
        for (java.util.Iterator<ChunkPos> it = placing.iterator(); it.hasNext() && put < places;) {
            ChunkPos pos = it.next();
            it.remove();
            tickets.add(pos);
            placed.add(pos);
            put++;
        }
        return put;
    }

    /** @return whether every one of these chunks has its ticket down */
    boolean placed(Collection<ChunkPos> chunks) {
        return placed.containsAll(chunks);
    }

    /** @return the chunks held by at least one preparation */
    int held() {
        return holders.size();
    }

    /** @return the tickets still to be put down */
    int waiting() {
        return placing.size();
    }

    /** @return the chunks let go of and not yet looked at */
    int releasing() {
        return releasing.size();
    }

    /** Forgets every ticket, as when the level they were on is gone. */
    void clear() {
        holders.clear();
        placing.clear();
        placed.clear();
        releasing.clear();
    }
}
