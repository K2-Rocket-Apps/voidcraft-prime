package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** P1's bounded handoff of whole dimension steps. One physics writer and one game-thread reader. */
public final class CollisionStepRing {
    public static final int MAX_BODIES = 128;
    /** One second of 60 Hz callbacks plus headroom, still inside the 1.5 second freshness limit. */
    public static final int CAPACITY = 64;
    /** Keep the previous per-tick bound on capture traversal, pose reporting and narrow phase. */
    static final int MAX_DRAIN = 32;

    public record Body(CollisionWitness.Sample sample, double deltaSeconds, boolean fixed, boolean sleeping,
            boolean loadFreeze, boolean unmodelledForces, long motionGeneration,
            Optional<WorldVector> knownLinearAcceleration) {
        public Body {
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

    public static final class Producer {
        private final AtomicReferenceArray<Step> slots;
        private final AtomicLong dropped = new AtomicLong();
        private volatile long produced;
        private volatile long consumed;

        private Producer(int capacity) {
            slots = new AtomicReferenceArray<>(capacity);
        }

        /** The callback retains this producer for its whole step, even across a game-thread fence. */
        public void offer(Step frame) {
            Objects.requireNonNull(frame);
            long tail = produced;
            if (tail - consumed >= slots.length()) {
                refuseStep();
                return;
            }
            slots.set((int) (tail & (slots.length() - 1)), frame);
            produced = tail + 1;
        }

        public void refuseStep() {
            dropped.incrementAndGet();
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

    public CollisionStepRing(int capacity) {
        if (capacity < 2 || capacity > CAPACITY || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("collision ring capacity must be a power of two in 2.." + CAPACITY);
        }
        this.capacity = capacity;
        current = new Producer(capacity);
    }

    public Producer producer() {
        return current;
    }

    public void clear() {
        invalidateResistance();
        current = new Producer(capacity);
    }

    public Drain drain() {
        Producer producer = current;
        long head = producer.consumed;
        long tail = producer.produced;
        int size = (int) (tail - head);
        if (producer.dropped.get() == 0 && size == 0) {
            return new Drain(List.of(), 0, 0);
        }
        // Retain an ordered suffix across the tick boundary. A real overrun still fences all frames.
        long end = head + Math.min(size, MAX_DRAIN);
        var frames = new ArrayList<Step>(Math.min(size, MAX_DRAIN));
        for (long index = head; index < end; index++) {
            frames.add(producer.slots.getAndSet((int) (index & (capacity - 1)), null));
        }
        producer.consumed = end;
        long lost = producer.dropped.get();
        if (lost != 0) {
            clear();
            return new Drain(List.of(), lost, size);
        }
        return new Drain(List.copyOf(frames), 0, size);
    }
}
