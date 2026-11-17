package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.event.RegisteredListener;
import org.valkyrienskies.core.api.events.CollisionEvent;
import org.valkyrienskies.core.api.physics.ContactPoint;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Issue #644 (A1, ADR-0165): records what Valkyrien Skies' own {@code @VsBeta} collision events report, and nothing
 * else. Developer range only: the three listeners exist only while a range case records, and are removed when it
 * ends, so an ordinary server registers nothing.
 *
 * <p>The listeners run on the physics thread. They copy each event into plain doubles at once (the engine may reuse
 * its vectors), filter to the recorded bodies' engine ids, and offer the copy to one bounded queue. They touch no
 * Minecraft object and no Voidcraft state. The game thread drains the queue and maps engine ids to ship handles.
 */
public final class VsNativeContacts {
    /** Points kept per event; the event's real count is always recorded beside them. */
    public static final int MAX_POINTS = 16;

    /** One engine event, copied on the physics thread. Engine ids are mapped on the game thread. */
    public record Raw(String phase, String dimension, long engineA, long engineB, long globalStep,
            long capturedNanos, int pointCount, List<CollisionBodyPort.ContactSample> points) { }

    private final ArrayBlockingQueue<Raw> queue;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong unselected = new AtomicLong();
    private final LongSupplier globalStep;
    private volatile Set<Long> selected = Set.of();
    private List<RegisteredListener> registrations = List.of();

    VsNativeContacts(int capacity, LongSupplier globalStep) {
        queue = new ArrayBlockingQueue<>(capacity);
        this.globalStep = globalStep;
    }

    /** Game thread. Empty stops recording and unregisters every listener. */
    synchronized void select(Set<Long> engineIds) {
        for (RegisteredListener registration : registrations) { registration.unregister(); }
        registrations = List.of();
        choose(engineIds);
        if (engineIds.isEmpty()) { return; }
        var api = ValkyrienSkies.api();
        registrations = List.of(
                api.getCollisionStartEvent().on((event, handler) -> accept("start", event)),
                api.getCollisionPersistEvent().on((event, handler) -> accept("persist", event)),
                api.getCollisionEndEvent().on((event, handler) -> accept("end", event)));
    }

    /** The bodies recorded from now on, with the queue and counters cleared; no listener is touched. */
    synchronized void choose(Set<Long> engineIds) {
        // A listener already inside accept() may still offer one event of the previous selection after the clear;
        // finish() deselects long before the next case starts, so a recording never sees one.
        queue.clear();
        dropped.set(0);
        unselected.set(0);
        selected = Set.copyOf(engineIds);
    }

    /** Physics thread. */
    void accept(String phase, CollisionEvent event) {
        Set<Long> bodies = selected;
        long a = event.getShipIdA();
        long b = event.getShipIdB();
        if (!bodies.contains(a) && !bodies.contains(b)) { unselected.incrementAndGet(); return; }
        long step = globalStep.getAsLong();
        long now = System.nanoTime();
        Collection<ContactPoint> points = event.getContactPoints();
        List<CollisionBodyPort.ContactSample> copied = new ArrayList<>(Math.min(points.size(), MAX_POINTS));
        for (ContactPoint point : points) {
            if (copied.size() >= MAX_POINTS) { break; }
            copied.add(new CollisionBodyPort.ContactSample(point(point.getPosition()), vector(point.getNormal()),
                    point.getSeparation(), vector(point.getVelocity())));
        }
        if (!queue.offer(new Raw(phase, event.getDimensionId(), a, b, step, now, points.size(),
                List.copyOf(copied)))) {
            dropped.incrementAndGet();
        }
    }

    List<Raw> drain() {
        List<Raw> events = new ArrayList<>(queue.size());
        queue.drainTo(events);
        return events;
    }

    long dropped() { return dropped.get(); }

    long unselected() { return unselected.get(); }

    private static WorldPoint point(Vector3dc v) { return new WorldPoint(v.x(), v.y(), v.z()); }

    private static WorldVector vector(Vector3dc v) { return new WorldVector(v.x(), v.y(), v.z()); }
}
