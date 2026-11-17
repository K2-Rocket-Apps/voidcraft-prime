package dev.voidcraft.model.weapon;

import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Pure-model planner for the Nullstar radial terrain wave (spec §10.2): a distance-ordered,
 * occluded flood that is metered per server tick.
 *
 * <p>Cells are popped nearest-first with {@code ExplosionVolume}'s deterministic rank
 * {@code (distSq, x, y, z)}. Air and pass-through cells cost nothing and are crossed for at most
 * {@link NullstarTuning#AIR_RUN_CELLS} consecutive cells, so the wave hugs surfaces instead of
 * flooding the sky. An affordable solid is planned for breaking at its full
 * {@code MaterialProfile.destroyCost()} and expands the wave; an unaffordable solid, an
 * unbreakable cell or a block entity is held and never expanded, so the wave cannot tunnel through
 * what it could not pay for. Ship cells are reported once per ship (at most
 * {@link NullstarTuning#MAX_SHIPS_SPLASHED_BY_WAVE}); unloaded cells are dropped uncharged.
 *
 * <p>The frontier never touches the world. The scheduler applies {@link Step#breaks()} through its
 * port and reports the outcome with {@link #confirm}; a successful break expands the wave, a failed
 * break becomes held (and is not expanded), and the caller refunds its cost.
 *
 * <p>Not thread-safe; one instance per wave.
 */
public final class NullstarFrontier {

    /** Why a step ended the wave, or {@link #RUNNING}. */
    public enum EndReason {
        RUNNING,
        POOL_EMPTY,
        FRONTIER_EMPTY,
        RADIUS
    }

    /**
     * First contact with a ship.
     *
     * @param ship the ship
     * @param firstCell the first of its cells the wave reached
     */
    public record ShipTouch(ShipKey ship, BlockCell firstCell) {}

    /**
     * One tick of planning.
     *
     * @param breaks cells to break this tick, in rank order, at most {@code breakCap}
     * @param cost total destroy cost of {@code breaks}
     * @param shipTouches ships first reached this step
     * @param heldCount cells held this step
     * @param unloadedCount unloaded cells dropped this step
     * @param radiusReached floor of the largest distance popped so far
     * @param exhausted whether the wave has nothing more to do
     * @param reason why it ended, or {@link EndReason#RUNNING}
     */
    public record Step(
            List<BlockCell> breaks,
            long cost,
            List<ShipTouch> shipTouches,
            int heldCount,
            int unloadedCount,
            int radiusReached,
            boolean exhausted,
            EndReason reason) {
        public Step {
            breaks = List.copyOf(breaks);
            shipTouches = List.copyOf(shipTouches);
        }
    }

    private record Node(long distSq, int x, int y, int z, int airRun) {}

    private static final Comparator<Node> RANK = Comparator
            .comparingLong(Node::distSq)
            .thenComparingInt(Node::x)
            .thenComparingInt(Node::y)
            .thenComparingInt(Node::z);

    private static final int[][] NEIGHBOURS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final BlockCell origin;
    private final MaterialCatalog catalog;
    /** A ship whose cells carry the wave (free, like a broken cell) instead of stopping it, never splashed. */
    private final Optional<ShipKey> conduit;
    private final long radiusSq;
    private final PriorityQueue<Node> queue = new PriorityQueue<>(RANK);
    private final Set<Long> enqueued = new HashSet<>();
    private final Map<ShipKey, BlockCell> ships = new LinkedHashMap<>();
    /** Planned breaks awaiting {@link #confirm}; expansion is deferred until a break succeeds. */
    private final Map<BlockCell, PendingBreak> pending = new HashMap<>();
    private final List<BlockCell> held = new ArrayList<>();
    private long maxDistSqPopped;
    private long cheapestHeldCost = Long.MAX_VALUE;
    private long cheapestSolidCost = Long.MAX_VALUE;
    /** Queued nodes reached via an air/pass run ({@code airRun > 0}). */
    private int airPassQueued;
    private boolean radiusClipped;
    private int ticks;

    private record PendingBreak(long price, Node node) {}

    private NullstarFrontier(BlockCell origin, NullstarTuning tuning, MaterialCatalog catalog,
            Optional<ShipKey> conduit) {
        this.origin = origin;
        this.catalog = catalog;
        this.conduit = conduit;
        this.radiusSq = (long) tuning.safetyRadius() * tuning.safetyRadius();
        enqueue(0, 0, 0, 0);
    }

    /**
     * Seeds a wave at a detonation cell.
     *
     * @param origin world cell of the detonation
     * @param tuning grade tuning (safety radius)
     * @param catalog materials pricing every solid
     * @return a fresh frontier
     */
    public static NullstarFrontier start(BlockCell origin, NullstarTuning tuning, MaterialCatalog catalog) {
        return start(origin, tuning, catalog, Optional.empty());
    }

    /**
     * Seeds a wave that starts inside a ship whose own splash is spent: her cells carry it on through her structure
     * at no cost and without being splashed again, so what is left reaches the world beyond her.
     *
     * @param conduit the ship the wave passes through
     */
    public static NullstarFrontier start(BlockCell origin, NullstarTuning tuning, MaterialCatalog catalog,
            Optional<ShipKey> conduit) {
        return new NullstarFrontier(
                Objects.requireNonNull(origin, "origin"),
                Objects.requireNonNull(tuning, "tuning"),
                Objects.requireNonNull(catalog, "catalog"),
                Objects.requireNonNull(conduit, "conduit"));
    }

    /**
     * Plans one tick.
     *
     * @param probe read-only world view
     * @param pool EU still available to the wave
     * @param breakCap maximum breaks this tick
     * @param popCap maximum cells probed this tick
     * @return the planned step
     */
    public Step step(TerrainProbe probe, long pool, int breakCap, int popCap) {
        Objects.requireNonNull(probe, "probe");
        if (breakCap < 0 || popCap < 0) {
            throw new IllegalArgumentException("caps must be non-negative");
        }
        ticks++;
        List<BlockCell> breaks = new ArrayList<>();
        List<ShipTouch> touches = new ArrayList<>();
        long remaining = pool;
        long cost = 0;
        int heldCount = 0;
        int unloaded = 0;
        int pops = 0;
        while (!queue.isEmpty() && pops < popCap && breaks.size() < breakCap && remaining >= 1) {
            Node n = queue.poll();
            pops++;
            if (n.airRun() > 0) {
                airPassQueued--;
            }
            maxDistSqPopped = Math.max(maxDistSqPopped, n.distSq());
            BlockCell cell = new BlockCell(origin.x() + n.x(), origin.y() + n.y(), origin.z() + n.z());
            TerrainProbe.Cell c = Objects.requireNonNull(probe.probe(cell), "probe result");
            TerrainProbe.Kind kind = c.kind();
            if (kind == TerrainProbe.Kind.SOLID && catalog.passesThrough(c.type())) {
                kind = TerrainProbe.Kind.PASS;
            }
            switch (kind) {
                case AIR, PASS -> {
                    int run = n.airRun() + 1;
                    if (run <= NullstarTuning.AIR_RUN_CELLS) {
                        expand(n, run);
                    }
                }
                case SOLID -> {
                    long price = catalog.profileOf(c.type()).destroyCost();
                    cheapestSolidCost = Math.min(cheapestSolidCost, price);
                    if (price <= remaining) {
                        remaining -= price;
                        cost += price;
                        breaks.add(cell);
                        // Expand only after confirm(broken) so a refused break cannot be tunnelled through.
                        pending.put(cell, new PendingBreak(price, n));
                    } else {
                        hold(cell, price);
                        heldCount++;
                    }
                }
                case UNBREAKABLE, BLOCK_ENTITY -> {
                    held.add(cell);
                    heldCount++;
                }
                case SHIP -> {
                    ShipKey ship = c.ship().orElseThrow(
                            () -> new IllegalArgumentException("SHIP cell without a ship at " + cell));
                    if (conduit.isPresent() && conduit.orElseThrow().equals(ship)) {
                        expand(n, 0); // her structure carries the wave on, free, like a broken cell
                    } else if (!ships.containsKey(ship) && ships.size() < NullstarTuning.MAX_SHIPS_SPLASHED_BY_WAVE) {
                        ships.put(ship, cell);
                        touches.add(new ShipTouch(ship, cell));
                    }
                }
                case UNLOADED -> unloaded++;
                default -> throw new IllegalStateException("unhandled kind " + kind);
            }
        }
        EndReason reason;
        // Plan: POOL_EMPTY when pool cannot pay the cheapest solid seen and no AIR/PASS-run nodes remain
        // queued. Pending breaks still expand on confirm, so they keep the wave RUNNING.
        if (remaining < 1) {
            reason = EndReason.POOL_EMPTY;
        } else if (cheapestSolidCost != Long.MAX_VALUE
                && remaining < cheapestSolidCost
                && airPassQueued == 0
                && pending.isEmpty()) {
            reason = EndReason.POOL_EMPTY;
        } else if (queue.isEmpty() && pending.isEmpty()) {
            reason = radiusClipped ? EndReason.RADIUS : EndReason.FRONTIER_EMPTY;
        } else {
            reason = EndReason.RUNNING;
        }
        int radius = (int) Math.floor(Math.sqrt((double) maxDistSqPopped));
        return new Step(breaks, cost, touches, heldCount, unloaded, radius, reason != EndReason.RUNNING, reason);
    }

    /**
     * Records what the world actually did with the last planned breaks. Failed cells become held;
     * the caller refunds their cost.
     *
     * @param broken cells the port broke
     * @param failed cells the port refused
     */
    public void confirm(List<BlockCell> broken, List<BlockCell> failed) {
        for (BlockCell cell : broken) {
            PendingBreak pb = pending.remove(cell);
            if (pb == null) {
                throw new IllegalArgumentException("not a pending break: " + cell);
            }
            expand(pb.node(), 0);
        }
        for (BlockCell cell : failed) {
            PendingBreak pb = pending.remove(cell);
            if (pb == null) {
                throw new IllegalArgumentException("not a pending break: " + cell);
            }
            hold(cell, pb.price());
        }
    }

    /** @return how many times {@link #step} has run */
    public int ticks() {
        return ticks;
    }

    /** @return the smallest destroy cost among held solids, or {@link Long#MAX_VALUE} if none */
    public long cheapestHeldCost() {
        return cheapestHeldCost;
    }

    /** @return every held cell so far, in the order it was held */
    public List<BlockCell> held() {
        return List.copyOf(held);
    }

    private void hold(BlockCell cell, long price) {
        held.add(cell);
        cheapestHeldCost = Math.min(cheapestHeldCost, price);
    }

    private void expand(Node n, int airRun) {
        for (int[] d : NEIGHBOURS) {
            enqueue(n.x() + d[0], n.y() + d[1], n.z() + d[2], airRun);
        }
    }

    private void enqueue(int dx, int dy, int dz, int airRun) {
        long distSq = (long) dx * dx + (long) dy * dy + (long) dz * dz;
        if (distSq > radiusSq) {
            radiusClipped = true;
            return;
        }
        if (enqueued.add(pack(dx, dy, dz))) {
            queue.add(new Node(distSq, dx, dy, dz, airRun));
            if (airRun > 0) {
                airPassQueued++;
            }
        }
    }

    private static long pack(int dx, int dy, int dz) {
        return ((long) (dx & 0x1FFFFF) << 42) | ((long) (dy & 0x1FFFFF) << 21) | (dz & 0x1FFFFF);
    }
}
