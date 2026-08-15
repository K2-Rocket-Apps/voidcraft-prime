package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerJobStalenessKey;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One immutable-snapshot topology job.
 *
 * <p>The worker builds a private graph from the snapshot and runs an engine against that copy. It
 * never mutates the live graph. Publication happens on the game thread after the staleness key
 * matches.
 */
public final class PowerTopologyJob {

    private final PowerJobStalenessKey staleness;
    private final PowerGraphSnapshot snapshot;
    private final String algorithm;
    private final int maxInput;
    private final int maxOutput;
    private final long wallBoundNanos;
    private final java.util.function.Supplier<ConnectivityEngine> engineFactory;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile PowerPublishedView result;
    private volatile PowerTopologyFault fault;
    private volatile long elapsedNanos;

    public PowerTopologyJob(
            PowerJobStalenessKey staleness,
            PowerGraphSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos) {
        this(staleness, snapshot, algorithm, maxInput, maxOutput, wallBoundNanos, null);
    }

    /**
     * Test seam: a same-package caller may supply the engine directly, so a test can hold the
     * worker inside {@code pump} and prove the cooperative mid-loop cancellation check without
     * racing a real engine that finishes in microseconds. Production resolves by algorithm name.
     */
    PowerTopologyJob(
            PowerJobStalenessKey staleness,
            PowerGraphSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallBoundNanos,
            java.util.function.Supplier<ConnectivityEngine> engineFactory) {
        this.staleness = Objects.requireNonNull(staleness, "staleness");
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
        if (maxInput < 1 || maxOutput < 1 || wallBoundNanos < 1L) {
            throw new IllegalArgumentException("job bounds must be positive");
        }
        this.maxInput = maxInput;
        this.maxOutput = maxOutput;
        this.wallBoundNanos = wallBoundNanos;
        this.engineFactory = engineFactory;
    }

    public PowerJobStalenessKey staleness() {
        return staleness;
    }

    public PowerGraphSnapshot snapshot() {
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

    public Optional<PowerPublishedView> result() {
        return Optional.ofNullable(result);
    }

    public Optional<PowerTopologyFault> fault() {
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
                fault = PowerTopologyFault.CANCELLED;
                return;
            }
            if (snapshot.size() > maxInput) {
                fault = PowerTopologyFault.INPUT_TOO_LARGE;
                return;
            }
            PowerGraph copy = PowerGraph.fromSnapshot(staleness.ship(), snapshot);
            ConnectivityEngine engine = createEngine();
            engine.attach(copy);
            int guard = 0;
            while (engine.hasPendingWork()) {
                if (cancelled.get()) {
                    fault = PowerTopologyFault.CANCELLED;
                    return;
                }
                if (System.nanoTime() - start > wallBoundNanos) {
                    fault = PowerTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
                int used = engine.pump(maxInput);
                if (used == 0) {
                    fault = PowerTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
                if (++guard > 1_000_000) {
                    fault = PowerTopologyFault.BUDGET_EXHAUSTED;
                    return;
                }
            }
            PowerPublishedView view = engine.view();
            if (view.networkOf().size() > maxOutput) {
                fault = PowerTopologyFault.OUTPUT_TOO_LARGE;
                return;
            }
            result = view;
        } finally {
            running.set(false);
            elapsedNanos = System.nanoTime() - start;
        }
    }

    private ConnectivityEngine createEngine() {
        if (engineFactory != null) {
            return engineFactory.get();
        }
        return switch (algorithm) {
            case "spanning-forest" -> new SpanningForestEngine();
            case "affected-network-rebuild" -> new AffectedNetworkEngine();
            case "full-rebuild-oracle" -> new FullRebuildOracle();
            default -> throw new IllegalArgumentException("unknown algorithm " + algorithm);
        };
    }
}
