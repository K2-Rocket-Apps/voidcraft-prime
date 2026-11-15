package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Bounded game-thread capture of reactor stocks, breaker stress and overload counters, including clean state. */
@CalledOn(ThreadRole.GAME)
public final class ReactorCapture {
    private final Thread owner = Thread.currentThread();
    private final ShipKey ship;
    private final int size;
    private final Iterator<Map.Entry<PowerNodeId, ReactorState>> reactors;
    private final Iterator<Map.Entry<PowerNodeId, Integer>> stress;
    private final Iterator<Map.Entry<Long, Integer>> unprotected;
    private final BooleanSupplier current;

    ReactorCapture(ShipKey ship, Map<PowerNodeId, ReactorState> reactors,
            Map<PowerNodeId, Integer> stress, Map<Long, Integer> unprotected, BooleanSupplier current) {
        this.ship = Objects.requireNonNull(ship, "ship");
        this.size = Math.addExact(Math.addExact(reactors.size(), stress.size()), unprotected.size());
        this.reactors = reactors.entrySet().iterator();
        this.stress = stress.entrySet().iterator();
        this.unprotected = unprotected.entrySet().iterator();
        this.current = Objects.requireNonNull(current, "current");
    }

    public ShipKey ship() { return ship; }
    public int size() { return size; }
    public boolean valid() { requireOwner(); return current.getAsBoolean(); }
    public boolean exhausted() {
        requireCurrent();
        return !reactors.hasNext() && !stress.hasNext() && !unprotected.hasNext();
    }

    /** Copies at most the shared allowance; no live entry or map escapes into an immutable page. */
    public Page next(int allowance) {
        requireCurrent();
        if (allowance < 0 || allowance > 128) { throw new IllegalArgumentException("invalid reactor page budget"); }
        var copiedReactors = new LinkedHashMap<PowerNodeId, ReactorState>();
        var copiedStress = new LinkedHashMap<PowerNodeId, Integer>();
        var copiedUnprotected = new LinkedHashMap<Long, Integer>();
        int remaining = allowance;
        while (remaining > 0 && reactors.hasNext()) {
            var entry = reactors.next(); copiedReactors.put(entry.getKey(), entry.getValue()); remaining--;
        }
        while (remaining > 0 && stress.hasNext()) {
            var entry = stress.next(); copiedStress.put(entry.getKey(), entry.getValue()); remaining--;
        }
        while (remaining > 0 && unprotected.hasNext()) {
            var entry = unprotected.next(); copiedUnprotected.put(entry.getKey(), entry.getValue()); remaining--;
        }
        return new Page(copiedReactors, copiedStress, copiedUnprotected);
    }

    /** Owned immutable values, safe for the storage writer; insertion order preserves the existing codec's order. */
    public record Page(Map<PowerNodeId, ReactorState> reactors,
            Map<PowerNodeId, Integer> breakerStress, Map<Long, Integer> unprotectedTicks) {
        public Page {
            reactors = Collections.unmodifiableMap(new LinkedHashMap<>(reactors));
            breakerStress = Collections.unmodifiableMap(new LinkedHashMap<>(breakerStress));
            unprotectedTicks = Collections.unmodifiableMap(new LinkedHashMap<>(unprotectedTicks));
        }
        public int examined() { return reactors.size() + breakerStress.size() + unprotectedTicks.size(); }
    }

    private void requireCurrent() {
        if (!valid()) { throw new IllegalStateException("reactor state changed or has unsettled work during capture"); }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("reactor capture requires game thread");
        }
    }
}
