package dev.voidcraft.domain.collision;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** Single active range, bounded physics-to-game observation queue. No engine or world references cross threads. */
public final class CollisionObservations {
    private final ArrayBlockingQueue<CollisionBodyPort.Observation> queue;
    private final AtomicLong dropped = new AtomicLong();
    private final LongSupplier nanoClock;
    private volatile Set<ShipHandle> selected = Set.of();

    public CollisionObservations(int capacity) {
        this(capacity, System::nanoTime);
    }

    CollisionObservations(int capacity, LongSupplier nanoClock) {
        queue = new ArrayBlockingQueue<>(capacity);
        this.nanoClock = nanoClock;
    }

    public synchronized void select(List<ShipHandle> bodies) {
        if (bodies.size() > 2) { throw new IllegalArgumentException("collision range records at most two bodies"); }
        selected = Set.of();
        queue.clear();
        dropped.set(0);
        selected = Set.copyOf(bodies);
    }

    public synchronized void accept(ShipKinematics sample, long globalStep, double deltaSeconds) {
        if (selected.contains(sample.ship())
                && !queue.offer(new CollisionBodyPort.Observation(sample, globalStep, deltaSeconds,
                        nanoClock.getAsLong()))) {
            dropped.incrementAndGet();
        }
    }

    public List<CollisionBodyPort.Observation> drain() {
        List<CollisionBodyPort.Observation> samples = new ArrayList<>(queue.size());
        queue.drainTo(samples);
        return samples;
    }

    public long dropped() { return dropped.get(); }
}
