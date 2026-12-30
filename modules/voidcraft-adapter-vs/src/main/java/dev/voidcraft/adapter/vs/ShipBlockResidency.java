package dev.voidcraft.adapter.vs;

import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.world.level.ChunkPos;

/**
 * Which shipyard regions {@link VsShipAdapter}'s block-residency tickets hold, and how wide (ADR-0030, Issue #473). A
 * ship's region is held whole on the tick she is seen, or grows. A gone ship's region is let go of a ring of chunks at
 * a time, within a budget of chunks a tick that every ship on the server shares, smaller in a tick that is late
 * already.
 *
 * <p><b>Why in steps.</b> For a region ticket of radius {@code r} the engine holds a square of chunks
 * {@value #RIM_CHUNKS} wider than {@code r} on every side, because a whole chunk needs its neighbours part made.
 * Saving them all in the tick a ticket lapsed stalled the server for more than a second.
 *
 * <p><b>Nothing waits.</b> A ship's own chunks, and {@value #MARGIN_CHUNKS} round them, are held on the tick she is
 * seen (ADR-0030's fifth amendment). There is no wider margin: until then a nine-chunk one was widened to in steps, and
 * every chunk of it was held and ticked for a read that takes an unread cell beyond her as open space anyway.
 *
 * <p>Pure bookkeeping: it is told where ships are and says which tickets to hold and to drop, so a test can run it with
 * no server. It renews every ticket every tick, so if the adapter stops running it they lapse. Server thread only.
 *
 * @param <L> what a level is; the adapter's is the server level
 */
final class ShipBlockResidency<L> {

    /**
     * The chunks held round a ship's own. The engine ticks entities only from two chunks in from a region's edge, and a
     * crew seat is an entity in the shipyard, so without these two her outermost chunks would stand still. Reads a
     * block or two beside her hull (repairs, breach fields, landing sites) are inside them too.
     */
    static final int MARGIN_CHUNKS = VsShipAdapter.BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN;

    /** Chunks the engine holds beyond a ticket's radius, at ever earlier stages of generation. */
    static final int RIM_CHUNKS = 12;

    /**
     * How long a region nobody asks for stays whole before it is let go of. It is as long as a ticket used to outlive
     * its ship, so a ship that is back within five seconds still loses nothing. It also outlasts what else is let go of
     * when a ship goes: her world chunks go at once, and {@link ShipPhysicsResidency}'s tickets lapse at her own.
     */
    static final int GRACE_TICKS = 100;

    /**
     * The chunks a tick, on average, that may be let go of. The engine saves each one, at about 0.4 ms, in what time a
     * tick has left over ({@link ChunkUnloadPace}).
     */
    static final int RELEASE_CHUNKS_PER_TICK = 40;

    /**
     * The least of the same for a tick that starts late, in which the engine saves only a small share of what waits. A
     * match that starts while the last one's ships are let go of runs late for some seconds, and this keeps its queue
     * short.
     */
    static final int RELEASE_CHUNKS_PER_LATE_TICK = 4;

    /**
     * A late tick lets go of one in this many of the chunks that gone ships hold, if that is more. The engine saves
     * what waits at the same rate, so a server that is always late still gives back what many ships leave behind.
     */
    private static final int LATE_TICKS_TO_RELEASE_ALL = 200;

    /** The radius of no ticket: one step narrower than the last that holds a chunk. */
    private static final int NOTHING = -RIM_CHUNKS - 1;

    /** Where the tickets go. */
    interface Tickets<L> {

        /** Adds a region ticket, or renews one already held. */
        void hold(L level, ChunkPos centre, int radius);

        /** Takes a region ticket away. */
        void drop(L level, ChunkPos centre, int radius);
    }

    private record Place<L>(L level, ChunkPos centre) { }

    private static final class Region {
        /** From the centre to the furthest of the ship's own chunks. */
        private int own;
        /** The radius of the ticket that holds it now. */
        private int radius = NOTHING;
        private long askedFor;

        private int margin() {
            return radius - own;
        }
    }

    /**
     * So many chunks a tick. A ticket cannot let go of part of a ring, so a ring dearer than that is let go of whole
     * and the ticks after it pay for it before the next. In late ticks it is the other way round: they put by for a
     * ring first, so that none is let go of in the tick that made the server late. A tick lets go of one ring, or
     * several that are no more than its share together; what it leaves over for that goes to the next of its kind.
     */
    private static final class Budget {
        private int perTick;
        private boolean slow;
        /** What is left to spend, or below zero what is still to be paid. */
        private int left;
        private boolean puttingBy;
        private int spent;

        private void startTick(int chunks, boolean slowTick) {
            left = (puttingBy && slowTick == slow ? left : Math.min(left, 0)) + chunks;
            perTick = chunks;
            slow = slowTick;
            puttingBy = false;
            spent = 0;
        }

        private boolean spend(int chunks) {
            if (left < (slow ? chunks : Math.min(chunks, perTick)) || spent > 0 && spent + chunks > perTick) {
                puttingBy = true;
                return false;
            }
            left -= chunks;
            spent += chunks;
            return true;
        }
    }

    private final Tickets<L> tickets;
    /** In the order they were first held, which is the order they are let go of in. */
    private final Map<Place<L>, Region> regions = new LinkedHashMap<>();
    private final Budget releasing = new Budget();
    private long now;
    /** The chunks that the regions of gone ships still held at the end of the last tick, their grace over. */
    private int heldByGoneShips;

    ShipBlockResidency(Tickets<L> tickets) {
        this.tickets = Objects.requireNonNull(tickets, "tickets");
    }

    /**
     * Asks for one ship's region this tick. Her own chunks and the margin are held before this returns.
     *
     * @param level the level her shipyard is in
     * @param centre the middle of her own chunks
     * @param own how many chunks from the centre to the furthest of her own
     */
    void keep(L level, ChunkPos centre, int own) {
        Place<L> place = new Place<>(level, centre);
        Region region = regions.computeIfAbsent(place, unknown -> new Region());
        region.own = own;
        region.askedFor = now;
        int due = own + MARGIN_CHUNKS;
        if (region.radius < due) {
            resize(place, region, due);
        } else {
            tickets.hold(level, centre, region.radius);
        }
    }

    /**
     * Ends a tick's asking: lets go of what nobody has asked for lately.
     *
     * @param timeToSpare whether the engine will find time this tick to save chunks nobody holds
     */
    void settle(boolean timeToSpare) {
        releasing.startTick(timeToSpare ? RELEASE_CHUNKS_PER_TICK : Math.min(RELEASE_CHUNKS_PER_TICK,
                Math.max(RELEASE_CHUNKS_PER_LATE_TICK, heldByGoneShips / LATE_TICKS_TO_RELEASE_ALL)), !timeToSpare);
        release();
        now++;
    }

    private void release() {
        heldByGoneShips = 0;
        for (Iterator<Map.Entry<Place<L>, Region>> all = regions.entrySet().iterator(); all.hasNext();) {
            var entry = all.next();
            Place<L> place = entry.getKey();
            Region region = entry.getValue();
            // A hull that grew to one side has a new middle. What the old one holds is hers still, so it costs nothing
            // to stop holding it twice.
            int radius = !asked(region) && insideAnother(place, region) ? NOTHING : region.radius;
            int due = due(place, region);
            while (radius > due && releasing.spend(ring(radius))) {
                radius--;
            }
            if (due == NOTHING) {
                heldByGoneShips += held(radius);
            }
            if (radius == NOTHING) {
                tickets.drop(place.level(), place.centre(), region.radius);
                all.remove();
            } else if (radius < region.radius) {
                resize(place, region, radius);
            } else if (!asked(region)) {
                tickets.hold(place.level(), place.centre(), radius);
            }
        }
    }

    private boolean asked(Region region) {
        return region.askedFor == now;
    }

    /** The radius a region is due to shrink to: a ship's own margin, all of a region in its grace, or nothing. */
    private int due(Place<L> place, Region region) {
        if (asked(region)) {
            // A hull that lost her far end holds more than she is due, and that goes the same way.
            return region.own + MARGIN_CHUNKS;
        }
        // What an earlier middle of a hull held is no gone ship's, so once her present one has its whole margin the
        // rest needs no grace.
        return regions.entrySet().stream().filter(other -> asked(other.getValue())
                        && other.getValue().margin() >= MARGIN_CHUNKS && other.getKey().level().equals(place.level())
                        && distance(other.getKey().centre(), place.centre()) <= other.getValue().own)
                .mapToInt(other -> other.getValue().radius - distance(other.getKey().centre(), place.centre())).max()
                .orElse(now - region.askedFor <= GRACE_TICKS ? region.radius : NOTHING);
    }

    private static int distance(ChunkPos one, ChunkPos other) {
        return Math.max(Math.abs(one.x - other.x), Math.abs(one.z - other.z));
    }

    private boolean insideAnother(Place<L> place, Region region) {
        return regions.entrySet().stream().anyMatch(other -> asked(other.getValue())
                && other.getKey().level().equals(place.level())
                && distance(other.getKey().centre(), place.centre()) + region.radius <= other.getValue().radius);
    }

    private void resize(Place<L> place, Region region, int radius) {
        int before = region.radius;
        region.radius = radius;
        // The new ticket goes on before the old one comes off, so no chunk under both is ever without one.
        tickets.hold(place.level(), place.centre(), radius);
        if (before != NOTHING) {
            tickets.drop(place.level(), place.centre(), before);
        }
    }

    /** How many chunks a ticket holds, the rim included. */
    private static int held(int radius) {
        int side = 2 * (radius + RIM_CHUNKS) + 1;
        return radius == NOTHING ? 0 : side * side;
    }

    /**
     * How many chunks the outermost ring a ticket holds is. A radius below zero is a ticket too weak to make even its
     * own chunk whole. The last of them, {@code -RIM_CHUNKS}, holds that one chunk, barely begun, and nothing else.
     */
    private static int ring(int radius) {
        return Math.max(1, 8 * (radius + RIM_CHUNKS));
    }
}
