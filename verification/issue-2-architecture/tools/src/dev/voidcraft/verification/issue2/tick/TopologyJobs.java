package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded asynchronous topology work from ADR-0002, Decision D2 phase P4.
 *
 * <p>Jobs run on a Voidcraft worker pool that never touches Minecraft,
 * Valkyrien Skies, or a mutable domain graph. Progress is stepped
 * deterministically here so the races are reproducible rather than timing
 * dependent.</p>
 *
 * <p>Revision 2 fixed the finding all three reviews raised: staleness is keyed
 * per region rather than by one global structure version, so an edit on one ship
 * can no longer invalidate every other ship's rebuild, and a rejected result
 * returns its region to the dirty set instead of stranding it. The reject reason
 * now says whether the obligation was returned.</p>
 *
 * <p>Revision 6 removes the unreachable completion-overflow debt registry.
 * Constructor arithmetic admits every pending and running job into the
 * completion queue, and a contradiction fails loudly. Reachable publication
 * rejection leaves the exact region dirty; after a superseding edit this
 * requeue is intentionally redundant because the edit already retained it.</p>
 */
public final class TopologyJobs {

    public enum RejectReason {
        EPOCH_CHANGED,
        REGION_SUPERSEDED,
        SHIP_NOT_ACTIVE,
        CANCELLED,
        SERVER_QUIESCING
    }

    public record Job(long id,
                      long shipId,
                      long shipEpoch,
                      String region,
                      long inputRegionVersion,
                      int remainingSteps,
                      boolean cancelled) {
    }

    public record Published(long jobId, long shipId, String region, long regionVersion) {
    }

    private final BoundedQueue<Job> pending;
    private final Map<Long, Job> running = new LinkedHashMap<>();
    private final BoundedQueue<Job> completed;
    private final Set<String> regionsInFlight = new LinkedHashSet<>();
    private final Map<RejectReason, Long> rejectionCounts = new LinkedHashMap<>();
    private final int maxConcurrent;
    private long nextJobId = 1L;
    private long publishedCount;
    private long obligationsReturned;

    public TopologyJobs(int queueCapacity, int maxConcurrent, int completedCapacity) {
        if (maxConcurrent <= 0) {
            throw new SpecViolation("topology worker concurrency must be bounded and positive");
        }
        if (completedCapacity < queueCapacity + maxConcurrent) {
            // Every scheduled job eventually finishes, so a completion queue
            // smaller than everything that can be in flight would refuse a
            // finished job and strand its region.
            throw new SpecViolation("topology completion capacity " + completedCapacity
                    + " must be at least pending capacity " + queueCapacity
                    + " plus concurrency " + maxConcurrent);
        }
        this.pending = new BoundedQueue<>("topology-pending", queueCapacity,
                BoundedQueue.Overflow.COALESCE, job -> job.shipId() + ":" + job.region());
        this.completed = new BoundedQueue<>("topology-completed", completedCapacity,
                BoundedQueue.Overflow.REJECT_NEW, null);
        this.maxConcurrent = maxConcurrent;
    }

    /** Enqueues rebuild work for a dirty region. Only P4 may schedule jobs. */
    public boolean enqueue(TickEngine engine,
                           LifecycleRegistry lifecycle,
                           AuthoritativeState state,
                           long shipId,
                           String region,
                           int steps) {
        engine.requirePhase("enqueuing a topology job", Phase.P4_PUBLISH_TOPOLOGY);
        Job job = new Job(nextJobId, shipId, lifecycle.epoch(shipId), region,
                state.regionVersion(region), steps, false);
        boolean accepted = pending.offer(job);
        if (accepted) {
            nextJobId++;
            regionsInFlight.add(regionKey(shipId, region));
            engine.record("TOPOLOGY_JOB_ENQUEUED", "job=" + job.id() + " ship=" + shipId + " region=" + region
                    + " inputRegionVersion=" + job.inputRegionVersion());
        } else {
            engine.record("TOPOLOGY_JOB_REFUSED", "ship=" + shipId + " region=" + region
                    + " reason=queue-full");
        }
        return accepted;
    }

    public boolean isRegionInFlight(long shipId, String region) {
        return regionsInFlight.contains(regionKey(shipId, region));
    }

    /** Advances the worker pool one step, standing in for progress between server ticks. */
    public void advanceWorkers() {
        while (running.size() < maxConcurrent) {
            Job next = pending.poll();
            if (next == null) {
                break;
            }
            running.put(next.id(), next);
        }
        List<Long> finished = new ArrayList<>();
        for (Map.Entry<Long, Job> entry : running.entrySet()) {
            Job job = entry.getValue();
            if (job.cancelled()) {
                finished.add(entry.getKey());
                acceptCompletion(job);
                continue;
            }
            Job stepped = new Job(job.id(), job.shipId(), job.shipEpoch(), job.region(),
                    job.inputRegionVersion(), job.remainingSteps() - 1, false);
            entry.setValue(stepped);
            if (stepped.remainingSteps() <= 0) {
                finished.add(entry.getKey());
                acceptCompletion(stepped);
            }
        }
        finished.forEach(running::remove);
    }

    /**
     * Constructor arithmetic guarantees room for everything that can be pending
     * or running. A refusal therefore means the bound and implementation disagree,
     * which is an invariant failure rather than a runtime backpressure path.
     */
    private void acceptCompletion(Job job) {
        if (!completed.offer(job)) {
            throw new SpecViolation("topology completion queue refused job " + job.id()
                    + " despite constructor capacity arithmetic");
        }
    }

    /** Part of the lifecycle fence: cooperative cancellation for one ship. */
    public int fenceShip(TickEngine engine, long shipId) {
        int cancelled = 0;
        for (Map.Entry<Long, Job> entry : running.entrySet()) {
            Job job = entry.getValue();
            if (job.shipId() == shipId && !job.cancelled()) {
                entry.setValue(new Job(job.id(), job.shipId(), job.shipEpoch(), job.region(),
                        job.inputRegionVersion(), job.remainingSteps(), true));
                cancelled++;
            }
        }
        cancelled += pending.evictMatching(job -> job.shipId() == shipId);
        regionsInFlight.removeIf(key -> key.startsWith(shipId + "|"));
        engine.record("TOPOLOGY_JOBS_CANCELLED", "ship=" + shipId + " count=" + cancelled);
        return cancelled;
    }

    /**
     * Publishes completed jobs whose inputs are still valid. Everything else is
     * rejected with a named reason and its region is returned to the dirty set,
     * because a dropped rebuild obligation means permanently stale topology.
     */
    public List<Published> publishCompleted(TickEngine engine,
                                            LifecycleRegistry lifecycle,
                                            AuthoritativeState state) {
        engine.requirePhase("publishing topology results", Phase.P4_PUBLISH_TOPOLOGY);
        List<Published> published = new ArrayList<>();
        for (Job job : completed.drain()) {
            regionsInFlight.remove(regionKey(job.shipId(), job.region()));
            RejectReason reason = evaluate(engine, lifecycle, state, job);
            if (reason != null) {
                rejectionCounts.merge(reason, 1L, Long::sum);
                boolean returnable = reason != RejectReason.SHIP_NOT_ACTIVE
                        && reason != RejectReason.CANCELLED
                        && reason != RejectReason.SERVER_QUIESCING;
                if (returnable) {
                    state.requeueDirtyRegion(engine, job.region(), state.regionVersion(job.region()),
                            reason.name());
                    obligationsReturned++;
                }
                engine.record("TOPOLOGY_RESULT_REJECTED", "job=" + job.id() + " ship=" + job.shipId()
                        + " region=" + job.region() + " reason=" + reason
                        + " obligationReturned=" + returnable);
                continue;
            }
            published.add(new Published(job.id(), job.shipId(), job.region(), job.inputRegionVersion()));
            publishedCount++;
            engine.record("TOPOLOGY_RESULT_PUBLISHED", "job=" + job.id() + " ship=" + job.shipId()
                    + " region=" + job.region() + " regionVersion=" + job.inputRegionVersion());
        }
        return List.copyOf(published);
    }

    private RejectReason evaluate(TickEngine engine,
                                  LifecycleRegistry lifecycle,
                                  AuthoritativeState state,
                                  Job job) {
        if (job.cancelled()) {
            return RejectReason.CANCELLED;
        }
        if (engine.quiescing()) {
            return RejectReason.SERVER_QUIESCING;
        }
        if (lifecycle.state(job.shipId()) != LifecycleRegistry.State.ACTIVE) {
            return RejectReason.SHIP_NOT_ACTIVE;
        }
        if (job.shipEpoch() != lifecycle.epoch(job.shipId())) {
            return RejectReason.EPOCH_CHANGED;
        }
        if (job.inputRegionVersion() != state.regionVersion(job.region())) {
            return RejectReason.REGION_SUPERSEDED;
        }
        return null;
    }

    private static String regionKey(long shipId, String region) {
        return shipId + "|" + region;
    }

    public long rejections(RejectReason reason) {
        return rejectionCounts.getOrDefault(reason, 0L);
    }

    public long published() {
        return publishedCount;
    }

    public long obligationsReturned() {
        return obligationsReturned;
    }

    public int pendingCount() {
        return pending.size();
    }

    /** The configured worker concurrency; the sweep bounds {@code running} with it. */
    public int maxConcurrentWorkers() {
        return maxConcurrent;
    }

    public int runningCount() {
        return running.size();
    }

    public int regionsInFlightCount() {
        return regionsInFlight.size();
    }

    /**
     * The invariant that catches every in-flight leak: with nothing pending,
     * nothing running and nothing completed, no region may still be marked in
     * flight.
     */
    public boolean inFlightSetConsistent() {
        return pending.size() + running.size() + completed.size() > 0
                || regionsInFlight.isEmpty();
    }

    public String metrics() {
        return pending.metrics() + " " + completed.metrics() + " running=" + running.size()
                + " published=" + publishedCount + " obligationsReturned=" + obligationsReturned
                + " rejected=" + rejectionCounts;
    }
}
