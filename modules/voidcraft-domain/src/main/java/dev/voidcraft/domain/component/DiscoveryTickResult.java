package dev.voidcraft.domain.component;

/**
 * Bounded-work counters returned after one discovery or ownership-processing call.
 *
 * <p>{@code examinedCells} counts sampled cells for discovery and examined physical
 * component identities for ownership reconciliation.</p>
 */
public record DiscoveryTickResult(
        int examinedCells,
        int componentMutations,
        int completedJobs,
        int deferredJobs,
        int pendingJobs,
        int maximumQueuedJobs) {

    public DiscoveryTickResult {
        if (examinedCells < 0 || componentMutations < 0 || completedJobs < 0
                || deferredJobs < 0 || pendingJobs < 0 || maximumQueuedJobs < 0) {
            throw new IllegalArgumentException("discovery counters must not be negative");
        }
    }
}
