package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Bounded per-frame target leasing policy for exterior views.
 *
 * <p>The plan is allocation-free from the caller's perspective and names only panels already
 * known to the renderer. It does not discover blocks, load chunks, or promote a client observation
 * to an authoritative signal state.
 *
 * @param leases eligible panels retaining one of two pooled targets
 * @param updates leased panels that receive a secondary world render this frame
 */
public record ViewscreenRenderPlan(List<Lease> leases, List<Lease> updates) {

    /** At most two secondary world targets render in one frame. */
    public static final int MAX_TARGETS = 2;

    /** A panel at or inside this distance updates every frame. */
    public static final double FULL_RATE_DISTANCE_METRES = 16.0;

    /** A panel beyond this distance receives no target. */
    public static final double MAX_DISTANCE_METRES = 48.0;

    /** Distant retained panels update one frame in three. */
    public static final int DISTANT_FRAME_INTERVAL = 3;

    public ViewscreenRenderPlan {
        leases = List.copyOf(leases);
        updates = List.copyOf(updates);
        if (leases.size() > MAX_TARGETS || !leases.containsAll(updates)) {
            throw new IllegalArgumentException("viewscreen update must be a subset of bounded leases");
        }
    }

    /**
     * Builds one frame's deterministic lease and render-update plan.
     *
     * @param frame non-negative client frame sequence
     * @param candidates visible screen panels already evaluated by the block renderer
     * @return bounded target plan
     */
    public static ViewscreenRenderPlan forFrame(long frame, List<Candidate> candidates) {
        if (frame < 0L) {
            throw new IllegalArgumentException("frame must not be negative");
        }
        Objects.requireNonNull(candidates, "candidates");
        List<Candidate> eligible = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.eligible()) {
                eligible.add(candidate);
            }
        }
        eligible.sort(Comparator.comparingDouble(Candidate::distanceMetres)
                .thenComparingLong(Candidate::panelId));
        List<Lease> leases = new ArrayList<>(Math.min(MAX_TARGETS, eligible.size()));
        List<Lease> updates = new ArrayList<>(MAX_TARGETS);
        for (Candidate candidate : eligible) {
            if (leases.size() == MAX_TARGETS) {
                break;
            }
            Lease lease = new Lease(candidate.panelId(), candidate);
            leases.add(lease);
            if (candidate.distanceMetres() <= FULL_RATE_DISTANCE_METRES
                    || Math.floorMod(frame, DISTANT_FRAME_INTERVAL) == 0L) {
                updates.add(lease);
            }
        }
        return new ViewscreenRenderPlan(leases, updates);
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
