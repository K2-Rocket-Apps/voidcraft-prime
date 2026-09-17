package dev.voidcraft.domain.lock;

import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every live lock, indexed by the seat holding it and the ship it is on.
 *
 * <p>Bounded per observer, because a store keyed by a seat is a store a player can grow without
 * limit by designating one target after another. When a seat is full the least valuable lock goes —
 * one that is not guiding before one that is, and the oldest before the newest — so re-designating
 * never costs a crew the lock they are actually shooting with.
 *
 * <p>Retirement is a first-class operation rather than something a caller remembers. ADR-0039
 * Decision D10 made every per-observer store clear when its observer retires, for the reason that a
 * subsystem mapping or a standing designation outliving its seat is server state a player grows by
 * sitting down and standing up. A lock is exactly that kind of store.
 */
@CalledOn(ThreadRole.GAME)
public final class LockRegistry {

    private final Map<ObserverId, Map<ShipKey, LockRecord>> byObserver = new LinkedHashMap<>();
    private final LockTuning tuning;

    /**
     * @param tuning the lock tuning, whose per-observer cap this registry enforces
     */
    public LockRegistry(LockTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * One seat's lock on one ship.
     *
     * @param observer the seat
     * @param target the ship
     * @return the lock, or empty when that seat holds none on that ship
     */
    public Optional<LockRecord> of(ObserverId observer, ShipKey target) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, LockRecord> held = byObserver.get(observer);
        return held == null ? Optional.empty() : Optional.ofNullable(held.get(target));
    }

    /**
     * Every lock one seat holds.
     *
     * @param observer the seat
     * @return a copy, safe to iterate while the registry is being mutated
     */
    public List<LockRecord> allOf(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        Map<ShipKey, LockRecord> held = byObserver.get(observer);
        return held == null ? List.of() : List.copyOf(held.values());
    }

    /**
     * Every lock on the server.
     *
     * @return a copy, in a stable order
     */
    public Collection<LockRecord> all() {
        List<LockRecord> every = new ArrayList<>();
        for (Map<ShipKey, LockRecord> held : byObserver.values()) {
            every.addAll(held.values());
        }
        return List.copyOf(every);
    }

    /**
     * Stores a lock, evicting the seat's least valuable one first when the seat is full.
     *
     * @param record the lock
     * @return the lock this one displaced, empty when nothing was evicted
     */
    public Optional<LockRecord> put(LockRecord record) {
        Objects.requireNonNull(record, "record");
        Map<ShipKey, LockRecord> held =
                byObserver.computeIfAbsent(record.observer(), key -> new LinkedHashMap<>());
        Optional<LockRecord> evicted = Optional.empty();
        if (!held.containsKey(record.target()) && held.size() >= tuning.maxLocksPerObserver()) {
            evicted = leastValuable(held.values());
            evicted.ifPresent(victim -> held.remove(victim.target()));
        }
        held.put(record.target(), record);
        return evicted;
    }

    /**
     * Drops one lock.
     *
     * @param observer the seat
     * @param target the ship
     * @return the lock that was dropped, empty when there was none
     */
    public Optional<LockRecord> remove(ObserverId observer, ShipKey target) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, LockRecord> held = byObserver.get(observer);
        if (held == null) {
            return Optional.empty();
        }
        Optional<LockRecord> dropped = Optional.ofNullable(held.remove(target));
        if (held.isEmpty()) {
            byObserver.remove(observer);
        }
        return dropped;
    }

    /**
     * Drops every lock a retiring seat holds.
     *
     * @param observer the seat that has gone
     * @return the locks it was holding
     */
    public List<LockRecord> retire(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        Map<ShipKey, LockRecord> held = byObserver.remove(observer);
        return held == null ? List.of() : List.copyOf(held.values());
    }

    /**
     * Every lock anybody holds on one ship.
     *
     * @param target the ship
     * @return a copy
     */
    public List<LockRecord> onTarget(ShipKey target) {
        Objects.requireNonNull(target, "target");
        List<LockRecord> matching = new ArrayList<>();
        for (Map<ShipKey, LockRecord> held : byObserver.values()) {
            LockRecord record = held.get(target);
            if (record != null) {
                matching.add(record);
            }
        }
        return List.copyOf(matching);
    }

    /**
     * How many locks are held in total.
     *
     * @return the count
     */
    public int size() {
        int total = 0;
        for (Map<ShipKey, LockRecord> held : byObserver.values()) {
            total += held.size();
        }
        return total;
    }

    /**
     * How many seats hold at least one lock.
     *
     * @return the count
     */
    public int observers() {
        return byObserver.size();
    }

    /**
     * The lock a full seat gives up: one that is not guiding before one that is, then the oldest.
     */
    private static Optional<LockRecord> leastValuable(Collection<LockRecord> held) {
        return held.stream()
                .min((left, right) -> {
                    if (left.guiding() != right.guiding()) {
                        return left.guiding() ? 1 : -1;
                    }
                    return Long.compare(left.changedAt().tick(), right.changedAt().tick());
                });
    }
}
