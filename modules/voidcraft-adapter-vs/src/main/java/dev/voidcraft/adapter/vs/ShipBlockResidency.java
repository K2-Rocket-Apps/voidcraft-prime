package dev.voidcraft.adapter.vs;

import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.world.level.ChunkPos;

/**
 * Which shipyard regions {@link VsShipAdapter}'s block-residency tickets hold, and how wide (ADR-0030, Issue #473). It
 * widens a new ship's region, and lets a gone ship's region go, a ring of chunks at a time, each within a budget of
 * chunks a tick that every ship on the server shares. The budget is smaller in a tick that is long already.
 *
 * <p><b>Why in steps.</b> For a region ticket of radius {@code r} the engine holds a square of chunks
 * {@value #RIM_CHUNKS} wider than {@code r} on every side, because a whole chunk needs its neighbours part made. For
 * one Endeavour that is 2,209 chunks. Taking them on in the tick she was first seen, and saving them in the tick her
 * ticket lapsed, each stalled the server for more than a second.
 *
 * <p><b>What never waits.</b> A ship's own chunks, and {@value #NEAR_MARGIN_CHUNKS} round them, are held on the tick
 * she is seen, or grows. Only the rest of the {@value #MARGIN_CHUNKS}-chunk margin comes in steps, and until it is
 * there a read out in it answers {@code REGION_NOT_RESIDENT}, as a read beyond the margin always has.
 *
 * <p>Pure bookkeeping: it is told where ships are and says which tickets to hold and to drop, so a test can run it with
 * no server. It renews every ticket every tick, so if the adapter stops running it they lapse. Server thread only.
 *
 * @param <L> what a level is; the adapter's is the server level
 */
final class ShipBlockResidency<L> {

    /** The margin a ship's region widens to, in chunks round her own (ADR-0030 D2 sized it). */
    static final int MARGIN_CHUNKS = VsShipAdapter.BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN;

    /**
     * The part of the margin that is held at once. The engine ticks entities only from two chunks in from a region's
     * edge, and a crew seat is an entity in the shipyard, so without these two her outermost chunks would stand still.
     */
    static final int NEAR_MARGIN_CHUNKS = 2;

    /** Chunks the engine holds beyond a ticket's radius, at ever earlier stages of generation. */
    static final int RIM_CHUNKS = 12;

    /**
     * How long a region nobody asks for stays whole before it is let go of. It is as long as a ticket used to outlive
     * its ship, so a ship that is back within five seconds still loses nothing. It also outlasts what else is let go of
     * when a ship goes: her world chunks go at once, and {@link ShipPhysicsResidency}'s tickets lapse at her own.
     */
    static final int GRACE_TICKS = 100;

    /**
     * The chunks a tick, on average, that regions may take on: about one ring of an Endeavour's. A chunk was measured
     * at some 0.2 ms of the server thread, so that is about 30 ms.
     */
    static final int GROW_CHUNKS_PER_TICK = 160;

    /**
     * The same for a tick that starts late, or that belongs to a hull being built: such ticks are long already. It is
     * not zero, so that on a server that is always late a ship still gets her margin, in some 140 ticks.
     */
    static final int GROW_CHUNKS_PER_SLOW_TICK = 8;

    /** A hull's new blocks are discovered in the ticks after the one they went in, so those belong to the build too. */
    static final int BUILDING_TICKS = 2;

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
     * So many chunks a tick. A ticket cannot hold part of a ring, so a ring dearer than that is taken whole and the
     * ticks after it pay for it before the next. In slow ticks it is the other way round: they put by for a ring first,
     * so that none is taken in the tick that made the server late. A tick takes one ring, or several that are no more
     * than its share together; what it leaves over for that goes to the next of its kind.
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
    private final Budget growing = new Budget();
    private final Budget releasing = new Budget();
    private long now;
    private long buildingUntil;
    /** The chunks that the regions of gone ships still held at the end of the last tick, their grace over. */
    private int heldByGoneShips;

    ShipBlockResidency(Tickets<L> tickets) {
        this.tickets = Objects.requireNonNull(tickets, "tickets");
    }

    /**
     * Asks for one ship's region this tick. Her own chunks and the near margin are held before this returns.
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
        int atOnce = own + NEAR_MARGIN_CHUNKS;
        if (region.radius == NOTHING) {
            // A hull that lost or gained her outermost chunks has a new middle. What is held round it already costs
            // nothing to hold on to, and she does not wait for it behind everybody else's rings.
            atOnce = Math.max(atOnce, Math.min(own + MARGIN_CHUNKS, heldRound(level, centre)));
        }
        if (region.radius < atOnce) {
            resize(place, region, atOnce);
        } else {
            tickets.hold(level, centre, region.radius);
        }
    }

    /** Says that blocks were put into a ship this tick, or taken out of one. */
    void blocksChanged() {
        buildingUntil = now + BUILDING_TICKS;
    }

    /**
     * Ends a tick's asking: widens what is still narrow, and lets go of what nobody has asked for lately.
     *
     * @param timeToSpare whether the engine will find time this tick to save chunks nobody holds
     */
    void settle(boolean timeToSpare) {
        boolean growSlowly = !timeToSpare || now < buildingUntil;
        growing.startTick(growSlowly ? GROW_CHUNKS_PER_SLOW_TICK : GROW_CHUNKS_PER_TICK, growSlowly);
        releasing.startTick(timeToSpare ? RELEASE_CHUNKS_PER_TICK : Math.min(RELEASE_CHUNKS_PER_TICK,
                Math.max(RELEASE_CHUNKS_PER_LATE_TICK, heldByGoneShips / LATE_TICKS_TO_RELEASE_ALL)), !timeToSpare);
        grow();
        release();
        now++;
    }

    private void grow() {
        while (true) {
            // The narrowest margin first, so a new ship is not kept waiting behind others that are nearly whole.
            var next = regions.entrySet().stream()
                    .filter(entry -> asked(entry.getValue()) && entry.getValue().margin() < MARGIN_CHUNKS)
                    .min(Comparator.comparingInt(entry -> entry.getValue().margin())).orElse(null);
            if (next == null || !growing.spend(ring(next.getValue().radius + 1))) {
                return;
            }
            resize(next.getKey(), next.getValue(), next.getValue().radius + 1);
        }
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

    /** The widest radius round a chunk that lies inside one region held already. */
    private int heldRound(L level, ChunkPos centre) {
        return regions.entrySet().stream().filter(each -> each.getKey().level().equals(level))
                .mapToInt(each -> each.getValue().radius - distance(each.getKey().centre(), centre)).max()
                .orElse(NOTHING);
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
