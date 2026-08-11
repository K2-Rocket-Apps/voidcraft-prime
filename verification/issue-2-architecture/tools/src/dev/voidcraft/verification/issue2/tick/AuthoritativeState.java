package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Server-authoritative aggregates with monotonic versions.
 *
 * <p>Two mutation classes exist. Structural state (blocks, component existence
 * and health, topology) may change only in P2 and P8, which freezes structure
 * across P3 to P7. System state (allocation, charge, heat) may change only in
 * P5, P6, and P8. Phase P7 stages plans but commits nothing.</p>
 *
 * <p>Revision 2 changed three things the reviews found. Topology staleness is
 * keyed per region instead of by one global counter, so an edit on one ship can
 * no longer invalidate every other ship's in-flight rebuild. Mutations are
 * staged as whole plans that are admitted only if they fit the commit budget,
 * so a partially committed interaction cannot be journalled as if it had
 * completed. And the set of aggregates changed this tick is published, so
 * replication no longer copies the whole world every tick.</p>
 */
public final class AuthoritativeState {

    public record Aggregate(String id, boolean structural, long version, Map<String, Long> values) {
    }

    public record Intent(String aggregateId, String field, long value) {
    }

    /**
     * An interaction's complete set of mutations. A plan commits entirely or not
     * at all; it is never split across ticks, because a half-applied plan cannot
     * be described truthfully in the causal journal.
     */
    public record Plan(String planId, long shipId, long shipEpoch, String cause, List<Intent> intents) {
    }

    /** A committed plan together with the exact versions surrounding its mutations. */
    public record CommittedPlan(Plan plan,
                                Map<String, Long> versionsBefore,
                                Map<String, Long> versionsAfter) {

        public String planId() {
            return plan.planId();
        }

        public long shipId() {
            return plan.shipId();
        }
    }

    public enum PlanReject {
        LIFECYCLE_CHANGED,
        EPOCH_CHANGED
    }

    private final Map<String, Aggregate> aggregates = new TreeMap<>();
    private final Map<String, Long> regionVersions = new TreeMap<>();
    private final Map<String, Long> dirtyRegions = new LinkedHashMap<>();
    private final Set<String> dirtyAggregatesThisTick = new LinkedHashSet<>();
    private final Set<Long> shipsDirtyThisTick = new TreeSet<>();
    private final BoundedQueue<Plan> stagedPlans;
    private final Map<PlanReject, Long> planRejections = new LinkedHashMap<>();

    public AuthoritativeState(int stagedPlanCapacity) {
        this.stagedPlans = new BoundedQueue<>("staged-plans", stagedPlanCapacity,
                BoundedQueue.Overflow.REJECT_NEW, null);
    }

    public void declare(String id, boolean structural, Map<String, Long> initial) {
        declareWithVersion(id, structural, initial, 0L);
    }

    /** Rehydration path: a reloaded aggregate keeps the version it was saved at. */
    public void declareWithVersion(String id, boolean structural, Map<String, Long> initial, long version) {
        aggregates.put(id, new Aggregate(id, structural, version, new TreeMap<>(initial)));
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    public long read(TickEngine engine, String aggregateId, String field, long fallback) {
        engine.assertStateReadAllowed(aggregateId + "." + field);
        Aggregate aggregate = aggregates.get(aggregateId);
        return aggregate == null ? fallback : aggregate.values().getOrDefault(field, fallback);
    }

    /**
     * Read path for the replication and persistence phases. It is phase-gated
     * rather than a deep copy: revision 1 duplicated every aggregate twice per
     * tick, which is work proportional to total state on an idle server.
     */
    public long committedRead(TickEngine engine, String aggregateId, String field, long fallback) {
        engine.requirePhase("reading committed state", Phase.P9_DERIVE_REPLICATION,
                Phase.P10_PERSIST_AND_PUBLISH);
        Aggregate aggregate = aggregates.get(aggregateId);
        return aggregate == null ? fallback : aggregate.values().getOrDefault(field, fallback);
    }

    public long version(String aggregateId) {
        Aggregate aggregate = aggregates.get(aggregateId);
        return aggregate == null ? -1L : aggregate.version();
    }

    public boolean exists(String aggregateId) {
        return aggregates.containsKey(aggregateId);
    }

    public Map<String, Long> fieldsOf(String aggregateId) {
        Aggregate aggregate = aggregates.get(aggregateId);
        return aggregate == null ? Map.of() : Map.copyOf(aggregate.values());
    }

    // ------------------------------------------------------------------
    // Mutation
    // ------------------------------------------------------------------

    public void mutateStructural(TickEngine engine, String aggregateId, String field, long value, String cause) {
        if (!engine.phase().allowsStructuralMutation()) {
            throw new SpecViolation("structural mutation of " + aggregateId + "." + field
                    + " attempted in " + engine.phase()
                    + "; structure is frozen outside P2_APPLY_STRUCTURE_EVENTS and P8_COMMIT");
        }
        apply(aggregateId, field, value, true);
        engine.record("STRUCTURAL_MUTATION", aggregateId + "." + field + "=" + value + " cause=" + cause);
    }

    public void mutateSystem(TickEngine engine, String aggregateId, String field, long value, String cause) {
        if (!engine.phase().allowsSystemMutation()) {
            throw new SpecViolation("system mutation of " + aggregateId + "." + field
                    + " attempted in " + engine.phase()
                    + "; system state changes only in P5_SOLVE_POWER, P6_SOLVE_SYSTEMS, and P8_COMMIT");
        }
        apply(aggregateId, field, value, false);
        engine.record("SYSTEM_MUTATION", aggregateId + "." + field + "=" + value + " cause=" + cause);
    }

    private void apply(String aggregateId, String field, long value, boolean structural) {
        Aggregate current = aggregates.get(aggregateId);
        if (current == null) {
            throw new SpecViolation("aggregate " + aggregateId + " was never declared");
        }
        if (current.structural() != structural) {
            throw new SpecViolation("aggregate " + aggregateId + " is "
                    + (current.structural() ? "structural" : "system")
                    + " state and cannot be mutated through the other class");
        }
        Map<String, Long> updated = new TreeMap<>(current.values());
        updated.put(field, value);
        aggregates.put(aggregateId, new Aggregate(aggregateId, structural, current.version() + 1, updated));
        dirtyAggregatesThisTick.add(aggregateId);
        int colon = aggregateId.indexOf(':');
        if (colon >= 0) {
            try {
                shipsDirtyThisTick.add(Long.parseLong(aggregateId.substring(colon + 1)));
            } catch (NumberFormatException ignored) {
                // Aggregate ids that do not name a ship simply do not mark one dirty.
            }
        }
    }

    // ------------------------------------------------------------------
    // Per-region topology invalidation
    // ------------------------------------------------------------------

    /**
     * Invalidates one derived region. The version is per region, so unrelated
     * structural work elsewhere in the world cannot supersede this region's
     * in-flight rebuild.
     */
    public void markStructureDirty(TickEngine engine, String region) {
        if (!engine.phase().allowsStructuralMutation()) {
            throw new SpecViolation("topology invalidation of region " + region + " attempted in "
                    + engine.phase() + "; invalidation accompanies a structural change");
        }
        long version = regionVersions.merge(region, 1L, Long::sum);
        dirtyRegions.put(region, version);
        engine.record("TOPOLOGY_DIRTY", region + " atRegionVersion=" + version);
    }

    public long regionVersion(String region) {
        return regionVersions.getOrDefault(region, 0L);
    }

    public Map<String, Long> takeDirtyRegions(TickEngine engine) {
        engine.requirePhase("draining dirty topology regions", Phase.P4_PUBLISH_TOPOLOGY);
        Map<String, Long> taken = new LinkedHashMap<>(dirtyRegions);
        dirtyRegions.clear();
        return taken;
    }

    /**
     * Returns a region to the dirty set. Shedding a dirty region would leave
     * derived topology permanently stale, so this is the only permitted response
     * to a refused schedule or a rejected result.
     */
    public void requeueDirtyRegion(TickEngine engine, String region, long atRegionVersion, String why) {
        engine.requirePhase("re-marking a region", Phase.P4_PUBLISH_TOPOLOGY);
        dirtyRegions.merge(region, atRegionVersion, Math::max);
        engine.record("TOPOLOGY_DIRTY_REQUEUED", region + " atRegionVersion=" + atRegionVersion + " why=" + why);
    }

    public int dirtyRegionCount() {
        return dirtyRegions.size();
    }

    public boolean isRegionDirty(String region) {
        return dirtyRegions.containsKey(region);
    }

    // ------------------------------------------------------------------
    // Plans
    // ------------------------------------------------------------------

    public boolean stagePlan(TickEngine engine, Plan plan) {
        engine.requirePhase("staging a mutation plan", Phase.P7_RESOLVE_INTERACTIONS);
        boolean accepted = stagedPlans.offer(plan);
        engine.record(accepted ? "PLAN_STAGED" : "PLAN_REFUSED",
                "plan=" + plan.planId() + " ship=" + plan.shipId() + " intents=" + plan.intents().size()
                        + " cause=" + plan.cause());
        return accepted;
    }

    public List<Plan> stagedPlans(TickEngine engine) {
        if (engine.phase() != null && engine.phase().ordinal() > Phase.P8_COMMIT.ordinal()) {
            throw new SpecViolation("staged plans read in " + engine.phase()
                    + "; replication and persistence may read committed state only");
        }
        return stagedPlans.view();
    }

    public int stagedPlanCount() {
        return stagedPlans.size();
    }

    /**
     * Commits every staged plan atomically. A plan whose ship left ACTIVE or
     * whose epoch moved since P7 is refused whole, so a plan can never be half
     * applied and the journal can only describe what actually happened.
     */
    public List<CommittedPlan> commitStagedPlans(TickEngine engine, LifecycleRegistry lifecycle) {
        engine.requirePhase("committing staged plans", Phase.P8_COMMIT);
        List<CommittedPlan> committed = new ArrayList<>();
        for (Plan plan : stagedPlans.drain()) {
            if (lifecycle.state(plan.shipId()) != LifecycleRegistry.State.ACTIVE) {
                planRejections.merge(PlanReject.LIFECYCLE_CHANGED, 1L, Long::sum);
                engine.record("PLAN_REJECTED", "plan=" + plan.planId() + " reason=LIFECYCLE_CHANGED");
                continue;
            }
            if (lifecycle.epoch(plan.shipId()) != plan.shipEpoch()) {
                planRejections.merge(PlanReject.EPOCH_CHANGED, 1L, Long::sum);
                engine.record("PLAN_REJECTED", "plan=" + plan.planId() + " reason=EPOCH_CHANGED");
                continue;
            }
            Set<String> changedAggregates = new LinkedHashSet<>();
            for (Intent intent : plan.intents()) {
                changedAggregates.add(intent.aggregateId());
            }
            Map<String, Long> before = versionsOf(changedAggregates);
            for (Intent intent : plan.intents()) {
                Aggregate target = aggregates.get(intent.aggregateId());
                if (target == null) {
                    throw new SpecViolation("plan " + plan.planId() + " targets undeclared aggregate "
                            + intent.aggregateId());
                }
                if (target.structural()) {
                    mutateStructural(engine, intent.aggregateId(), intent.field(), intent.value(), plan.cause());
                } else {
                    mutateSystem(engine, intent.aggregateId(), intent.field(), intent.value(), plan.cause());
                }
            }
            committed.add(new CommittedPlan(plan, before, versionsOf(changedAggregates)));
        }
        return List.copyOf(committed);
    }

    private Map<String, Long> versionsOf(Set<String> aggregateIds) {
        Map<String, Long> versions = new LinkedHashMap<>();
        for (String aggregateId : aggregateIds) {
            versions.put(aggregateId, version(aggregateId));
        }
        return Map.copyOf(versions);
    }

    public long planRejections(PlanReject reason) {
        return planRejections.getOrDefault(reason, 0L);
    }

    // ------------------------------------------------------------------
    // Dirty publication for replication and persistence
    // ------------------------------------------------------------------

    public Set<String> dirtyAggregatesThisTick(TickEngine engine) {
        engine.requirePhase("reading the tick's dirty aggregate set", Phase.P9_DERIVE_REPLICATION,
                Phase.P10_PERSIST_AND_PUBLISH);
        return Set.copyOf(dirtyAggregatesThisTick);
    }

    public Set<Long> shipsDirtyThisTick(TickEngine engine) {
        engine.requirePhase("reading the tick's dirty ship set", Phase.P4_PUBLISH_TOPOLOGY,
                Phase.P5_SOLVE_POWER, Phase.P6_SOLVE_SYSTEMS, Phase.P9_DERIVE_REPLICATION,
                Phase.P10_PERSIST_AND_PUBLISH);
        return Set.copyOf(shipsDirtyThisTick);
    }

    public void clearTickDirty(TickEngine engine) {
        engine.requirePhase("clearing the tick's dirty sets", Phase.P10_PERSIST_AND_PUBLISH);
        dirtyAggregatesThisTick.clear();
        shipsDirtyThisTick.clear();
    }

    /** Drops every aggregate belonging to a ship whose state has been released. */
    public void releaseShip(TickEngine engine, long shipId) {
        engine.requirePhase("releasing ship state", Phase.P10_PERSIST_AND_PUBLISH);
        aggregates.keySet().removeIf(id -> id.endsWith(":" + shipId));
        regionVersions.keySet().removeIf(region -> region.endsWith("ship" + shipId));
        dirtyRegions.keySet().removeIf(region -> region.endsWith("ship" + shipId));
        engine.record("STATE_RELEASED", "ship=" + shipId);
    }

    public int aggregateCount() {
        return aggregates.size();
    }

    public String metrics() {
        return "aggregates=" + aggregates.size() + " regions=" + regionVersions.size()
                + " dirtyRegions=" + dirtyRegions.size() + " " + stagedPlans.metrics()
                + " planRejections=" + planRejections;
    }
}
