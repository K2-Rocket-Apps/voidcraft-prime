package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Game-thread capture of durable energy and priorities, including clean state. Workers receive pages only. */
@CalledOn(ThreadRole.GAME)
public final class PowerAllocationCapture {
    private final Thread owner = Thread.currentThread();
    private final ShipKey ship;
    private final int size;
    private final Iterator<Map.Entry<PowerNodeId, Integer>> stored;
    private final Iterator<Map.Entry<PowerNodeId, PowerPriority>> priorities;
    private final BooleanSupplier current;

    PowerAllocationCapture(ShipKey ship, Map<PowerNodeId, Integer> stored,
            Map<PowerNodeId, PowerPriority> priorities, BooleanSupplier current) {
        this.ship = Objects.requireNonNull(ship, "ship");
        size = Math.addExact(stored.size(), priorities.size());
        this.stored = stored.entrySet().iterator(); this.priorities = priorities.entrySet().iterator();
        this.current = Objects.requireNonNull(current, "current");
    }

    public ShipKey ship() { return ship; }
    public int size() { return size; }
    public boolean valid() { requireOwner(); return current.getAsBoolean(); }
    public boolean exhausted() { requireOwner(); return !stored.hasNext() && !priorities.hasNext(); }

    /** Copies at most 128 entries in total, never a live Map.Entry. The caller also owns the per-tick budget. */
    public Page next(int allowance) {
        requireOwner();
        if (allowance < 0 || allowance > 128) { throw new IllegalArgumentException("invalid allocation page budget"); }
        if (!valid()) { throw new IllegalStateException("power allocation changed during capture"); }
        var copiedStored = new LinkedHashMap<PowerNodeId, Integer>();
        var copiedPriorities = new LinkedHashMap<PowerNodeId, PowerPriority>();
        int remaining = allowance;
        while (remaining > 0 && stored.hasNext()) {
            var entry = stored.next(); copiedStored.put(entry.getKey(), entry.getValue()); remaining--;
        }
        while (remaining > 0 && priorities.hasNext()) {
            var entry = priorities.next(); copiedPriorities.put(entry.getKey(), entry.getValue()); remaining--;
        }
        return new Page(copiedStored, copiedPriorities);
    }

    /** Independent immutable values, safe to aggregate and encode on the serialized storage writer. */
    public record Page(Map<PowerNodeId, Integer> storedEnergy, Map<PowerNodeId, PowerPriority> priorities) {
        public Page { storedEnergy = Map.copyOf(storedEnergy); priorities = Map.copyOf(priorities); }
        public int examined() { return storedEnergy.size() + priorities.size(); }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("allocation capture requires game thread");
        }
    }
}
