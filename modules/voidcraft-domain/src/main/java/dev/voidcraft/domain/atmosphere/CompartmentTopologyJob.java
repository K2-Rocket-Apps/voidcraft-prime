package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CompartmentJobStalenessKey;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.CompartmentSnapshot;
import dev.voidcraft.model.atmosphere.CompartmentTopologyFault;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * One immutable-snapshot compartment-topology job.
 *
 * <p>The worker builds a private grid from the snapshot and runs an engine against that copy. It
 * never mutates the live grid. Publication happens on the game thread after the staleness key
 * matches.
 */
public final class CompartmentTopologyJob {

    private final CompartmentJobStalenessKey staleness;
    private final CompartmentSnapshot snapshot;
    private final String algorithm;
    private final int maxInput;
    private final int maxOutput;
    private final long wallBoundNanos;
    private final CompartmentPublishedView continuity;
    private final long mintWatermark;
    private final Supplier<CompartmentEngine> engineFactory;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile CompartmentPublishedView result;
    private volatile CompartmentTopologyFault fault;
    private volatile long elapsedNanos;

    public CompartmentTopologyJob(
            CompartmentJobStalenessKey staleness,
            CompartmentSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos) {
        this(staleness, snapshot, algorithm, maxInput, maxOutput, wallBoundNanos,
                null, 1L, null);
    }

    /**
     * A job that continues the live engine's identity lineage: the worker's rebuild votes each
     * compartment toward the id it carried in {@code continuity} and mints fresh ids at or above
     * {@code mintWatermark}, so an adopted result keys the same rooms by the same ids the next
     * live publication will.
     */
    public CompartmentTopologyJob(
            CompartmentJobStalenessKey staleness,
            CompartmentSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos,
            CompartmentPublishedView continuity,
            long mintWatermark) {
        this(staleness, snapshot, algorithm, maxInput, maxOutput, wallBoundNanos,
                continuity, mintWatermark, null);
    }

    /**
     * Test seam: a same-package caller may supply the engine directly, so a test can hold the
     * worker inside {@code pump} and prove the cooperative mid-loop cancellation check without
     * racing a real engine that finishes in microseconds. Production resolves by algorithm name.
     */
    CompartmentTopologyJob(
            CompartmentJobStalenessKey staleness,
            CompartmentSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos,
            Supplier<CompartmentEngine> engineFactory) {
        this(staleness, snapshot, algorithm, maxInput, maxOutput, wallBoundNanos,
                null, 1L, engineFactory);
    }

    private CompartmentTopologyJob(
            CompartmentJobStalenessKey staleness,
            CompartmentSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos,
            CompartmentPublishedView continuity,
            long mintWatermark,
            Supplier<CompartmentEngine> engineFactory) {
        this.staleness = Objects.requireNonNull(staleness, "staleness");
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
        if (maxInput < 1 || maxOutput < 1 || wallBoundNanos < 1L) {
            throw new IllegalArgumentException("job bounds must be positive");
        }
        this.maxInput = maxInput;
        this.maxOutput = maxOutput;
        this.wallBoundNanos = wallBoundNanos;
        this.continuity = continuity;
        this.mintWatermark = mintWatermark;
        this.engineFactory = engineFactory;
    }

    public CompartmentJobStalenessKey staleness() {
        return staleness;
    }

    public CompartmentSnapshot snapshot() {
        return snapshot;
    }

    public String algorithm() {
        return algorithm;
    }

    public ShipKey ship() {
        return staleness.ship();
    }

    public void cancel() {
        cancelled.set(true);
    }

    public boolean cancelled() {
        return cancelled.get();
    }

    public boolean running() {
        return running.get();
    }

    public Optional<CompartmentPublishedView> result() {
        return Optional.ofNullable(result);
    }

    public Optional<CompartmentTopologyFault> fault() {
        return Optional.ofNullable(fault);
    }

    public long elapsedNanos() {
        return elapsedNanos;
    }

    /** Run on a worker or inline executor. Safe to call once. */
    public void run() {
        running.set(true);
        long start = System.nanoTime();
        try {
            if (cancelled.get()) {
                fault = CompartmentTopologyFault.CANCELLED;
                return;
            }
            if (snapshot.size() > maxInput) {
                fault = CompartmentTopologyFault.INPUT_TOO_LARGE;
                return;
            }
            CompartmentGrid copy = CompartmentGrid.fromSnapshot(snapshot);
            CompartmentEngine engine = createEngine();
            if (continuity != null) {
                engine.attach(copy, continuity, mintWatermark);
            } else {
                engine.attach(copy);
            }
            int guard = 0;
            while (engine.hasPendingWork()) {
                if (cancelled.get()) {
                    fault = CompartmentTopologyFault.CANCELLED;
                    return;
                }
                if (System.nanoTime() - start > wallBoundNanos) {
                    fault = CompartmentTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
                int used = engine.pump(maxInput);
                if (used == 0) {
                    fault = CompartmentTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
                if (++guard > 1_000_000) {
                    fault = CompartmentTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
            }
            CompartmentPublishedView view = engine.view();
            if (view.compartments().size() + view.connections().size() > maxOutput) {
                fault = CompartmentTopologyFault.OUTPUT_TOO_LARGE;
                return;
            }
            result = view;
        } finally {
            running.set(false);
            elapsedNanos = System.nanoTime() - start;
        }
    }

    private CompartmentEngine createEngine() {
        if (engineFactory != null) {
            return engineFactory.get();
        }
        return switch (algorithm) {
            case RegionGraphEngine.NAME -> new RegionGraphEngine();
            case FrontierFloodEngine.NAME -> new FrontierFloodEngine();
            case FullFloodOracle.NAME -> new FullFloodOracle();
            default -> throw new IllegalArgumentException("unknown algorithm " + algorithm);
        };
    }
}
