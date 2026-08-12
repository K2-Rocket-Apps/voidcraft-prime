package dev.voidcraft.verification.issue5;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.ships.ShipPhysicsListener;
import org.valkyrienskies.core.api.world.PhysLevel;

/**
 * Physics-thread capability probe: applies a bounded world-space force to one
 * ship for a bounded number of physics ticks and reports what it measured.
 *
 * <p>This is a probe, not a thruster. Issue #5's scope says force application is
 * exercised "only as a VS capability probe, not a Voidcraft thruster feature",
 * and ADR-0001 assigns force units, cadence semantics, and torque correctness to
 * Issue #11. What is claimed here is narrow: that the documented
 * {@code PhysShip} force methods can be called from a {@link ShipPhysicsListener}
 * attachment, on a thread that is not the server thread, and that the ship's
 * game-tick kinematics respond.</p>
 *
 * <h2>Thread contract</h2>
 *
 * <p>Everything this class touches on the physics thread is a primitive, a JOML
 * vector it allocated itself, or the {@link PhysShip} it was handed. It never
 * reaches for a {@code Level}, a block entity, or any Minecraft state, which is
 * the invariant ADR-0001 and ADR-0002 both state. Measurements leave the physics
 * thread as immutable maps through a concurrent queue and are written to the
 * evidence file by the server thread that drains it — a one-way handoff, never a
 * shared mutable structure.</p>
 */
public final class ForceProbeAttachment implements ShipPhysicsListener {

    /** An immutable instruction published by the game thread and read by the physics thread. */
    private record Burst(String label, double forceX, double forceY, double forceZ, long ticks) {
    }

    private final AtomicReference<Burst> pending = new AtomicReference<>();
    private final AtomicLong remainingTicks = new AtomicLong();
    private final AtomicLong observedTicks = new AtomicLong();
    private final Queue<Map<String, Object>> published = new ConcurrentLinkedQueue<>();

    /** Physics-thread only. Guarded by the physics tick being single-threaded per ship. */
    private final Deque<Double> recentDeltas = new ArrayDeque<>();
    private Burst active;

    /**
     * Schedules a force burst. Called from the server thread.
     *
     * @param label   evidence label so the checker can find this burst's samples
     * @param force   world-space force, in the units Valkyrien Skies uses; Issue #11 owns what they mean
     * @param ticks   number of physics ticks to apply it for
     */
    public void scheduleBurst(String label, Vector3d force, long ticks) {
        pending.set(new Burst(label, force.x(), force.y(), force.z(), ticks));
    }

    /** Drains everything the physics thread has published. Called from the server thread. */
    public void drainInto(List<Map<String, Object>> sink) {
        Map<String, Object> sample;
        while ((sample = published.poll()) != null) {
            sink.add(sample);
        }
    }

    public long observedPhysicsTicks() {
        return observedTicks.get();
    }

    @Override
    public void physTick(PhysShip physShip, PhysLevel physLevel) {
        physTick(physShip, physLevel, Double.NaN);
    }

    /**
     * Synchronised even though every observed run reported a single physics
     * thread. {@code recentDeltas} and {@code active} are ordinary fields, and
     * "Valkyrien Skies happens to call this from one thread today" is an
     * assumption rather than a contract. The evidence records the thread name on
     * every sample so the assumption is checked rather than trusted, and the
     * monitor costs nothing at 60 Hz.
     */
    @Override
    public synchronized void physTick(PhysShip physShip, PhysLevel physLevel, double delta) {
        observedTicks.incrementAndGet();
        if (!Double.isNaN(delta)) {
            recentDeltas.addLast(delta);
            while (recentDeltas.size() > 240) {
                recentDeltas.removeFirst();
            }
        }

        Burst scheduled = pending.getAndSet(null);
        if (scheduled != null) {
            active = scheduled;
            remainingTicks.set(scheduled.ticks());
            publish(physShip, delta, active, "burst-start");
        }

        if (active == null) {
            return;
        }

        long left = remainingTicks.decrementAndGet();
        if (left < 0) {
            publish(physShip, delta, active, "burst-end");
            active = null;
            remainingTicks.set(0);
            return;
        }

        physShip.applyWorldForce(new Vector3d(active.forceX(), active.forceY(), active.forceZ()),
                physShip.getTransform().getPosition());

        // One sample per burst boundary plus a sparse middle sample keeps the
        // evidence file readable; a 60 Hz full trace would bury the transitions
        // it exists to show.
        if (left % 20 == 0) {
            publish(physShip, delta, active, "burst-tick");
        }
    }

    private void publish(PhysShip physShip, double delta, Burst burst, String kind) {
        Map<String, Object> sample = new LinkedHashMap<>();
        sample.put("kind", kind);
        sample.put("label", burst.label());
        sample.put("shipId", physShip.getId());
        sample.put("physicsThread", Thread.currentThread().getName());
        sample.put("physicsThreadId", Thread.currentThread().getId());
        sample.put("deltaMillis", delta);
        sample.put("meanDeltaMillis", meanDelta());
        sample.put("physicsTicksObserved", observedTicks.get());
        sample.put("appliedForceInWorld", Evidence.vector(burst.forceX(), burst.forceY(), burst.forceZ()));
        sample.put("mass", physShip.getMass());
        sample.put("momentOfInertiaTrace", traceOfInertia(physShip));
        sample.put("positionInWorld", Evidence.vector(
                physShip.getTransform().getPosition().x(),
                physShip.getTransform().getPosition().y(),
                physShip.getTransform().getPosition().z()));
        sample.put("velocityInWorld", Evidence.vector(
                physShip.getVelocity().x(), physShip.getVelocity().y(), physShip.getVelocity().z()));
        published.add(sample);
    }

    private double meanDelta() {
        if (recentDeltas.isEmpty()) {
            return Double.NaN;
        }
        double total = 0.0;
        for (Double value : recentDeltas) {
            total += value;
        }
        return total / recentDeltas.size();
    }

    private static double traceOfInertia(PhysShip physShip) {
        return physShip.getMomentOfInertia().m00()
                + physShip.getMomentOfInertia().m11()
                + physShip.getMomentOfInertia().m22();
    }
}
