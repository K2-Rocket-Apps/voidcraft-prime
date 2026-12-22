package dev.voidcraft.adapter.vs;

import java.util.Objects;
import net.minecraft.world.level.ChunkPos;

/**
 * Which shipyard regions {@link VsShipAdapter}'s block-residency tickets hold (ADR-0030), pulled out so that a test can
 * run it with no server. It says what the adapter does today: a ship's whole region, margin and all, on the tick she is
 * seen, and nothing about a ship that is gone, whose ticket lapses.
 *
 * @param <L> what a level is; the adapter's is the server level
 */
final class ShipBlockResidency<L> {

    /** The margin a ship's region grows to, in chunks round her own blocks (ADR-0030 D2 sized it). */
    static final int MARGIN_CHUNKS = VsShipAdapter.BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN;

    /** The part of the margin that has to be held at once. */
    static final int NEAR_MARGIN_CHUNKS = 2;

    /** Chunks the engine holds beyond a ticket's radius, at ever earlier stages of generation. */
    static final int RIM_CHUNKS = 12;

    /** How long a region nobody asks for stays whole. */
    static final int GRACE_TICKS = 100;

    /** The chunks a tick that may be let go of, over all ships. */
    static final int RELEASE_CHUNKS_PER_TICK = 40;

    /** Where the tickets go. */
    interface Tickets<L> {

        /** Adds a region ticket, or renews one already held. */
        void hold(L level, ChunkPos centre, int radius);

        /** Takes a region ticket away. */
        void drop(L level, ChunkPos centre, int radius);
    }

    private final Tickets<L> tickets;

    ShipBlockResidency(Tickets<L> tickets) {
        this.tickets = Objects.requireNonNull(tickets, "tickets");
    }

    /**
     * Asks for one ship's region this tick.
     *
     * @param level the level her shipyard is in
     * @param centre the middle of her own chunks
     * @param own how many chunks from the centre to the furthest of her own
     */
    void keep(L level, ChunkPos centre, int own) {
        tickets.hold(level, centre, own + MARGIN_CHUNKS);
    }

    /** Ends a tick's asking. */
    void settle() {
    }
}
