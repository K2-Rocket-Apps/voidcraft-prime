package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Bounded per-frame target leasing policy for exterior views.
 *
 * <p>The plan names only panels already known to the renderer. It does not discover blocks, load chunks,
 * or promote a client observation to an authoritative signal state. It leases the two nearest eligible
 * panels; which of them is rendered this frame — at most one — is the {@link ViewscreenPassScheduler}'s
 * decision (ADR-0083 D1), lease {@code i} being the scheduler's slot {@code i}.
 *
 * @param leases eligible panels retaining one of two pooled targets
 * @param updates the leased panel that receives a secondary world render this frame, if any
 */
public record ViewscreenRenderPlan(List<Lease> leases, List<Lease> updates) {

    /** At most two secondary world targets are held. */
    public static final int MAX_TARGETS = 2;

    /** At most one secondary world render runs in one frame (ADR-0083 D1). */
    public static final int MAX_PASSES_PER_FRAME = 1;

    /** A panel at or inside this distance refreshes at the near rate. */
    public static final double FULL_RATE_DISTANCE_METRES = 16.0;

    /** A panel beyond this distance receives no target. */
    public static final double MAX_DISTANCE_METRES = 48.0;

    /** Distant retained panels update at most one frame in three. */
    public static final int DISTANT_FRAME_INTERVAL = 3;

    public ViewscreenRenderPlan {
        leases = List.copyOf(leases);
        updates = List.copyOf(updates);
        if (leases.size() > MAX_TARGETS || updates.size() > MAX_PASSES_PER_FRAME || !leases.containsAll(updates)) {
            throw new IllegalArgumentException("viewscreen update must be a subset of bounded leases");
        }
    }

    /**
     * Builds one frame's deterministic lease and render-update plan.
     *
     * @param frame non-negative client frame sequence
     * @param nowNanos the frame's time
     * @param candidates visible screen panels already evaluated by the block renderer
     * @param scheduler the pass scheduler, whose slot {@code i} is lease {@code i}
     * @return bounded target plan
     */
    public static ViewscreenRenderPlan forFrame(long frame, long nowNanos, List<Candidate> candidates,
            ViewscreenPassScheduler scheduler) {
        if (frame < 0L) {
            throw new IllegalArgumentException("frame must not be negative");
        }
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(scheduler, "scheduler");
        List<Candidate> eligible = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.eligible()) {
                eligible.add(candidate);
            }
        }
        eligible.sort(Comparator.comparingDouble(Candidate::distanceMetres)
                .thenComparingLong(Candidate::panelId));
        List<Lease> leases = new ArrayList<>(Math.min(MAX_TARGETS, eligible.size()));
        for (Candidate candidate : eligible) {
            if (leases.size() == MAX_TARGETS) {
                break;
            }
            leases.add(new Lease(candidate.panelId(), candidate));
        }
        int slot = scheduler.pick(frame, nowNanos,
                !leases.isEmpty(), leases.isEmpty() ? 0.0 : leases.get(0).candidate().distanceMetres(),
                leases.size() > 1, leases.size() > 1 ? leases.get(1).candidate().distanceMetres() : 0.0);
        return new ViewscreenRenderPlan(leases, slot == ViewscreenPassScheduler.NONE ? List.of()
                : List.of(leases.get(slot)));
    }

    /** One client-local panel candidate. */
    public record Candidate(
            long panelId,
            double distanceMetres,
            boolean visible,
            ViewscreenSignalState signal) {

        public Candidate {
            if (panelId <= 0L || !Double.isFinite(distanceMetres) || distanceMetres < 0.0) {
                throw new IllegalArgumentException("panel id and distance must be valid");
            }
            Objects.requireNonNull(signal, "signal");
        }

        private boolean eligible() {
            return visible
                    && distanceMetres <= MAX_DISTANCE_METRES
                    && (signal == ViewscreenSignalState.LIVE || signal == ViewscreenSignalState.DEGRADED);
        }
    }

    /** One retained target slot bound to a panel for this frame. */
    public record Lease(long panelId, Candidate candidate) {

        public Lease {
            if (panelId <= 0L) {
                throw new IllegalArgumentException("panel id must be positive");
            }
            Objects.requireNonNull(candidate, "candidate");
            if (candidate.panelId() != panelId) {
                throw new IllegalArgumentException("lease id does not match its candidate");
            }
        }
    }
}
