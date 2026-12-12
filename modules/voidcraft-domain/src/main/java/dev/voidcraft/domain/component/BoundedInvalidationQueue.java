package dev.voidcraft.domain.component;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Bounded downstream invalidation queue with correctness-preserving coalescing.
 *
 * <p>When a same-ship burst fills the queue, its retained entries collapse into one whole-ship
 * obligation. That is a bounded overload representation, not dropped work. A new ship beyond the
 * configured active-ship capacity is rejected so admission remains explicit.
 */
public final class BoundedInvalidationQueue {

    private final int capacity;
    private final Deque<TopologyInvalidation> queued = new ArrayDeque<>();
    private int maxObserved;

    public BoundedInvalidationQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("invalidation capacity must be positive");
        }
        this.capacity = capacity;
    }

    /** Offers one event, coalescing before considering rejection. */
    public OfferResult offer(TopologyInvalidation incoming) {
        Objects.requireNonNull(incoming, "incoming");
        TopologyInvalidation compatible = null;
        for (TopologyInvalidation existing : queued) {
            if (canCoalesce(existing, incoming)) {
                compatible = existing;
                break;
            }
        }
        if (compatible != null) {
            queued.remove(compatible);
            queued.addLast(merge(compatible, incoming, false));
            return OfferResult.COALESCED;
        }
        if (queued.size() < capacity) {
            queued.addLast(incoming);
            maxObserved = Math.max(maxObserved, queued.size());
            return OfferResult.ADDED;
        }
        List<TopologyInvalidation> sameShip = new ArrayList<>();
        for (TopologyInvalidation existing : queued) {
            if (existing.ship().equals(incoming.ship())) {
                sameShip.add(existing);
            }
        }
        if (sameShip.isEmpty()) {
            return OfferResult.REJECTED;
        }
        TopologyInvalidation collapsed = incoming;
        for (TopologyInvalidation existing : sameShip) {
            queued.remove(existing);
            collapsed = merge(existing, collapsed, true);
        }
        queued.addLast(collapsed);
        return OfferResult.COALESCED_TO_WHOLE_SHIP;
    }

    public Optional<TopologyInvalidation> poll() {
        return Optional.ofNullable(queued.pollFirst());
    }

    /**
     * Whether a region event can be retained without degrading it to a whole-ship obligation.
     * Damage uses this stricter reservation because its contract requires a region and forbids a
     * whole-ship rescan as overload handling.
     */
    public boolean canReserveRegion(
            ShipKey ship,
            BlockRegion region,
            Map<ShipKey, BlockRegion> reservations) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(reservations, "reservations");
        if (hasCompatibleRegion(ship, region) || reservations.containsKey(ship)) {
            return true;
        }
        long reservedSlots = reservations.entrySet().stream()
                .filter(entry -> !hasCompatibleRegion(entry.getKey(), entry.getValue()))
                .count();
        return queued.size() + reservedSlots < capacity;
    }

    /** Offers a region event without the queue's whole-ship overload fallback. */
    public OfferResult offerRegion(TopologyInvalidation incoming) {
        return offerRegionAfter(incoming, () -> { });
    }

    /**
     * Reserves the exact region before executing a synchronous game-thread mutation, publishing the queued
     * event only after the mutation returns. The mutation may fail and must not edit this queue.
     */
    public OfferResult offerRegionAfter(TopologyInvalidation incoming, Runnable mutation) {
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(mutation, "mutation");
        if (incoming.wholeShip() || incoming.region().isEmpty()) {
            throw new IllegalArgumentException("an exact region offer must carry only a region");
        }
        for (TopologyInvalidation existing : queued) {
            if (!existing.wholeShip() && canCoalesce(existing, incoming)) {
                var combined = merge(existing, incoming, false);
                mutation.run();
                queued.remove(existing);
                queued.addLast(combined);
                return OfferResult.COALESCED;
            }
        }
        if (queued.size() < capacity) {
            mutation.run();
            queued.addLast(incoming);
            maxObserved = Math.max(maxObserved, queued.size());
            return OfferResult.ADDED;
        }
        return OfferResult.REJECTED;
    }

    /** Returns at most {@code limit} queued consequences for one ship without consuming them. */
    public List<TopologyInvalidation> snapshot(ShipKey ship, int limit) {
        Objects.requireNonNull(ship, "ship");
        if (limit < 1) {
            throw new IllegalArgumentException("snapshot limit must be positive");
        }
        List<TopologyInvalidation> result = new ArrayList<>();
        for (TopologyInvalidation invalidation : queued) {
            if (invalidation.ship().equals(ship)) {
                result.add(invalidation);
                if (result.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(result);
    }

    private boolean hasCompatibleRegion(ShipKey ship, BlockRegion region) {
        return queued.stream().anyMatch(entry -> entry.ship().equals(ship)
                && !entry.wholeShip()
                && entry.region().filter(existing -> touches(existing, region)).isPresent());
    }

    /** Filters for one component and placement before applying the result limit. */
    public List<TopologyInvalidation> snapshotMatching(
            ShipKey ship,
            dev.voidcraft.model.component.ComponentKey component,
            BlockCell cell,
            int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(cell, "cell");
        if (limit < 1) {
            throw new IllegalArgumentException("snapshot limit must be positive");
        }
        List<TopologyInvalidation> result = new ArrayList<>();
        for (TopologyInvalidation invalidation : queued) {
            if (invalidation.ship().equals(ship)
                    && (invalidation.wholeShip()
                            || invalidation.component().filter(component::equals).isPresent()
                            || invalidation.region().filter(region -> region.contains(cell)).isPresent())) {
                result.add(invalidation);
                if (result.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(result);
    }

    public int size() {
        return queued.size();
    }

    public int capacity() {
        return capacity;
    }

    public int maxObserved() {
        return maxObserved;
    }

    /** Drops retained work for a tombstoned ship so it cannot occupy active capacity. */
    public void releaseShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        queued.removeIf(event -> event.ship().equals(ship));
    }

    private static boolean canCoalesce(TopologyInvalidation left, TopologyInvalidation right) {
        if (!left.ship().equals(right.ship())) {
            return false;
        }
        if (left.wholeShip() || right.wholeShip()) {
            return true;
        }
        if (left.component().isPresent()
                && left.component().equals(right.component())
                && left.region().isEmpty()
                && right.region().isEmpty()) {
            return true;
        }
        return left.region().isPresent()
                && right.region().isPresent()
                && touches(left.region().orElseThrow(), right.region().orElseThrow());
    }

    private static boolean touches(BlockRegion left, BlockRegion right) {
        return overlapsOrAdjacent(left.min().x(), left.max().x(), right.min().x(), right.max().x())
                && overlapsOrAdjacent(left.min().y(), left.max().y(), right.min().y(), right.max().y())
                && overlapsOrAdjacent(left.min().z(), left.max().z(), right.min().z(), right.max().z());
    }

    private static boolean overlapsOrAdjacent(int amin, int amax, int bmin, int bmax) {
        return (long) amin <= (long) bmax + 1L && (long) bmin <= (long) amax + 1L;
    }

    private static TopologyInvalidation merge(
            TopologyInvalidation left, TopologyInvalidation right, boolean forceWholeShip) {
        boolean wholeShip = forceWholeShip || left.wholeShip() || right.wholeShip();
        Optional<BlockRegion> region = Optional.empty();
        if (!wholeShip && left.region().isPresent() && right.region().isPresent()) {
            BlockRegion a = left.region().orElseThrow();
            BlockRegion b = right.region().orElseThrow();
            region = Optional.of(BlockRegion.between(
                    new BlockCell(
                            Math.min(a.min().x(), b.min().x()),
                            Math.min(a.min().y(), b.min().y()),
                            Math.min(a.min().z(), b.min().z())),
                    new BlockCell(
                            Math.max(a.max().x(), b.max().x()),
                            Math.max(a.max().y(), b.max().y()),
                            Math.max(a.max().z(), b.max().z()))));
        } else if (!wholeShip) {
            region = left.region().isPresent() ? left.region() : right.region();
        }
        Optional<dev.voidcraft.model.component.ComponentKey> component =
                left.component().equals(right.component()) ? left.component() : Optional.empty();
        Set<InvalidationTopic> topics = new LinkedHashSet<>(left.topics());
        topics.addAll(right.topics());
        OptionalLong parent = left.parentSequence().equals(right.parentSequence())
                ? left.parentSequence()
                : OptionalLong.empty();
        return new TopologyInvalidation(
                left.ship(),
                region,
                component,
                wholeShip,
                InvalidationSource.COALESCED,
                Math.max(left.version(), right.version()),
                topics,
                left.tick().isAfter(right.tick()) ? left.tick() : right.tick(),
                parent,
                Math.addExact(left.causeCount(), right.causeCount()));
    }

    public enum OfferResult {
        ADDED,
        COALESCED,
        COALESCED_TO_WHOLE_SHIP,
        REJECTED
    }
}
