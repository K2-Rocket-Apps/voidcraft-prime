package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** P1's bounded handoff of whole dimension steps. One physics writer and one game-thread reader. */
public final class CollisionStepRing {
    public static final int MAX_BODIES = 128;
    /** One second of 60 Hz callbacks plus headroom, still inside the 1.5 second freshness limit. */
    public static final int CAPACITY = 64;
    /** Keep the previous per-tick bound on capture traversal, pose reporting and narrow phase. */
    static final int MAX_DRAIN = 32;

    /** Confirmed filters in force for the interval STARTING at this sample, never a prediction. */
    public record Ownership(boolean terrain, Set<ShipHandle> peers) {
        public static final Ownership NONE = new Ownership(false, Set.of());

        public Ownership {
            peers = Set.copyOf(peers);
            if (peers.size() >= MAX_BODIES) {
                throw new IllegalArgumentException("too many peers in a collision step");
            }
        }
    }

    public record Body(CollisionWitness.Sample sample, double deltaSeconds, boolean fixed, boolean sleeping,
            boolean loadFreeze, boolean unmodelledForces, long motionGeneration,
            Optional<WorldVector> knownLinearAcceleration, Ownership ownership) {
        public Body(CollisionWitness.Sample sample, double deltaSeconds, boolean fixed, boolean sleeping,
                boolean loadFreeze, boolean unmodelledForces, long motionGeneration,
                Optional<WorldVector> knownLinearAcceleration) {
            this(sample, deltaSeconds, fixed, sleeping, loadFreeze, unmodelledForces, motionGeneration,
                    knownLinearAcceleration, Ownership.NONE);
        }

        /** Add a confirmed filter without forgetting any other filter in the same interval. */
        public Body withOwnedPeer(ShipHandle peer) {
            if (sample.kinematics().ship().ship().equals(peer.ship())) {
                throw new IllegalArgumentException("self collision filter");
            }
            if (ownership.peers().contains(peer)) {
                return this;
            }
            var peers = new HashSet<>(ownership.peers());
            peers.add(peer);
            return withOwnership(new Ownership(ownership.terrain(), peers));
        }

        public Body withOwnedTerrain() {
            return ownership.terrain() ? this : withOwnership(new Ownership(true, ownership.peers()));
        }

        /** Reuse a whole confirmed snapshot instead of copying a growing peer set once per contact. */
        public Body withConfirmedFilters(Ownership confirmed) {
            if (confirmed.equals(Ownership.NONE)) { return this; }
            for (var peer : confirmed.peers()) {
                if (sample.kinematics().ship().ship().equals(peer.ship())) {
                    throw new IllegalArgumentException("self collision filter");
                }
            }
            if (ownership.equals(Ownership.NONE)) { return withOwnership(confirmed); }
            var peers = new HashSet<>(ownership.peers());
            peers.addAll(confirmed.peers());
            return withOwnership(new Ownership(ownership.terrain() || confirmed.terrain(), peers));
        }

        private Body withOwnership(Ownership confirmed) {
            return new Body(sample, deltaSeconds, fixed, sleeping, loadFreeze, unmodelledForces,
                    motionGeneration, knownLinearAcceleration, confirmed);
        }

        boolean ownsPairWith(Body other) {
            return ownership.peers().contains(other.sample.kinematics().ship())
                    || other.ownership.peers().contains(sample.kinematics().ship());
        }

        public Body {
            Objects.requireNonNull(ownership);
            Objects.requireNonNull(sample);
            Objects.requireNonNull(knownLinearAcceleration);
            if (!(deltaSeconds > 0 && deltaSeconds <= 0.1) || motionGeneration <= 0) {
                throw new IllegalArgumentException("invalid collision physics step");
            }
        }
    }

    public record Step(DimensionKey dimension, long callback, long dimensionStep, long capturedNanos,
            List<Body> bodies, CollisionWitness.Engine engine, long captureCostNanos) {
        public Step {
            Objects.requireNonNull(dimension);
            Objects.requireNonNull(bodies);
            Objects.requireNonNull(engine);
            if (captureCostNanos < 0 || callback <= 0 || dimensionStep <= 0 || bodies.size() > MAX_BODIES) {
                throw new IllegalArgumentException("invalid collision batch");
            }
            bodies = List.copyOf(bodies);
        }
    }

    public record Drain(List<Step> steps, long dropped, int highWater) { }

    /** A slot and its turn are one publication. A null step records a refused body batch. */
    private record Slot(long turn, Step step) { }

    public static final class Producer {
        private final AtomicReferenceArray<Slot> slots;
        private volatile long produced;
        // Game thread only. The writer never waits for the reader and cannot move its cursor.
        private long consumed;

        private Producer(int capacity) {
            slots = new AtomicReferenceArray<>(capacity);
        }

        /** The callback retains this producer for its whole step, even across a game-thread fence. */
        public void offer(Step frame) {
            publish(Objects.requireNonNull(frame));
        }

        public void refuseStep() {
            publish(null);
        }

        private void publish(Step frame) {
            long tail = produced;
            slots.set((int) (tail & (slots.length() - 1)), new Slot(tail, frame));
            produced = tail + 1;
        }
    }

    public record Resistance(Body a, Body b, WorldPoint at, WorldVector impulse) { }

    private volatile List<YieldContact.Plan> forecast = List.of();

    void publishResistance(List<YieldContact.Plan> plans) {
        forecast = List.copyOf(plans);
    }

    /** Physics thread. Never apply several independent estimates of one body's available momentum. */
    public List<Resistance> resistance(List<Body> bodies) {
        var current = forecast;
        if (current.isEmpty()) { return List.of(); }
        var result = new ArrayList<Resistance>();
        for (var plan : current) {
            var load = plan.solve(bodies).orElse(null);
            if (load != null && result.stream().noneMatch(prior -> prior.a == load.a() || prior.b == load.a()
                    || load.b() != null && (prior.a == load.b() || prior.b == load.b()))) {
                result.add(new Resistance(load.a(), load.b(), load.at(), load.onA()));
            }
        }
        return forecast == current ? List.copyOf(result) : List.of();
    }

    /** The published geometry is no longer the material under load. */
    public void invalidateResistance() {
        forecast = List.of();
    }

    private final int capacity;
    private volatile Producer current;
    // A detached overrun window can span two bounded game ticks. Late offers never extend it.
    private Producer remainder;
    private long boundary;

    public CollisionStepRing(int capacity) {
        if (capacity < 2 || capacity > CAPACITY || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("collision ring capacity must be a power of two in 2.." + CAPACITY);
        }
        this.capacity = capacity;
        remainder = null;
        current = new Producer(capacity);
    }

    public Producer producer() {
        return current;
    }

    public void clear() {
        invalidateResistance();
        remainder = null;
        current = new Producer(capacity);
    }

    public Drain drain() {
        Producer producer = remainder == null ? current : remainder;
        long tail = remainder == null ? producer.produced : boundary;
        long head = producer.consumed;
        if (head == tail) { return new Drain(List.of(), 0, 0); }
        if (tail - head > capacity) {
            // Fence the old writer before sampling the surviving window. A callback already
            // in flight can replace one slot, so still verify its turn before accepting it.
            current = new Producer(capacity);
            remainder = producer;
            tail = producer.produced;
            boundary = tail;
        }
        long start = Math.max(head, tail - capacity);
        long lost = start - head;
        long end = Math.min(tail, start + MAX_DRAIN);
        var frames = new ArrayList<Step>((int) (end - start));
        for (long index = start; index < end; index++) {
            int position = (int) (index & (capacity - 1));
            var slot = producer.slots.get(position);
            if (slot == null || slot.turn() != index || slot.step() == null) {
                // Keep only a continuous suffix. The tracker fences prior poses, support
                // and provisional contacts whenever lost is positive.
                lost += frames.size() + 1L;
                frames.clear();
                continue;
            }
            frames.add(slot.step());
            producer.slots.compareAndSet(position, slot, null);
        }
        producer.consumed = end;
        if (end == tail) { remainder = null; }
        if (lost != 0) { invalidateResistance(); }
        return new Drain(List.copyOf(frames), lost, (int) (tail - start));
    }
}
