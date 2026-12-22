package dev.voidcraft.adapter.fabric.scenario;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.world.level.ChunkPos;

/**
 * Brings a rectangle of chunks in from the outside, some rings a tick, before it is force-loaded (Issue #473).
 *
 * <p>For one whole chunk the engine holds a square {@value #RIM_CHUNKS} chunks wider on every side than what a ticket
 * asks for, begun but not finished. The two spawns of a match arena are 40 chunks, and forcing them made it take on
 * 1,472 in one tick, which was 873 ms on a slow machine. A weaker ticket holds the same square with a smaller one
 * finished in the middle, or none, so a ticket that grows stronger a step at a time takes it on ring by ring.
 *
 * <p>Pure bookkeeping, so a test can run it with no server. The tickets lapse by themselves. Server thread only.
 *
 * @param <L> what a level is
 */
final class ChunkApproach<L> {

    /** Chunks the engine holds beyond a ticket's radius, at ever earlier stages of generation. */
    static final int RIM_CHUNKS = 12;

    /** A forced chunk is held as by a ticket of this radius. */
    static final int FORCED_RADIUS = 2;

    /** The chunks a tick taken on, or one ring if that is more. */
    static final int CHUNKS_PER_TICK = 160;

    /** How long a ticket lasts. An approach nobody has asked for in that time has nothing left, and starts again. */
    static final int TICKET_TICKS = 20;

    /** Where the tickets go. */
    interface Tickets<L> {

        /** Adds a region ticket that lapses after {@link #TICKET_TICKS}. */
        void hold(L level, ChunkPos centre, int radius);
    }

    private record Area<L>(L level, ChunkPos centre, int radius) { }

    private record Reached(int radius, long tick) { }

    private final Tickets<L> tickets;
    private final Map<Area<L>, Reached> under = new HashMap<>();

    ChunkApproach(Tickets<L> tickets) {
        this.tickets = Objects.requireNonNull(tickets, "tickets");
    }

    /**
     * Takes on this tick's rings.
     *
     * @param level the level
     * @param min the rectangle's lowest chunk
     * @param max its highest
     * @param tick the server tick
     * @return whether everything is held that forcing the rectangle will hold
     */
    boolean advance(L level, ChunkPos min, ChunkPos max, long tick) {
        ChunkPos centre = new ChunkPos((min.x + max.x + 1) >> 1, (min.z + max.z + 1) >> 1);
        int half = Math.max(Math.max(centre.x - min.x, max.x - centre.x), Math.max(centre.z - min.z, max.z - centre.z));
        int enough = half + FORCED_RADIUS;
        Area<L> area = new Area<>(level, centre, enough);
        Reached before = under.get(area);
        int radius = before == null || tick - before.tick() > TICKET_TICKS ? -RIM_CHUNKS - 1 : before.radius();
        int chunks = 0;
        do {
            radius++;
            chunks += ring(radius);
        } while (radius < enough && chunks + ring(radius + 1) <= CHUNKS_PER_TICK);
        tickets.hold(level, centre, radius);
        if (radius < enough) {
            under.put(area, new Reached(radius, tick));
            return false;
        }
        under.remove(area);
        return true;
    }

    /** How many chunks the outermost ring is that a ticket of this radius holds. */
    private static int ring(int radius) {
        return Math.max(1, 8 * (radius + RIM_CHUNKS));
    }
}
