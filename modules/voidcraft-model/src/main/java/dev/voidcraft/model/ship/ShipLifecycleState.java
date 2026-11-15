package dev.voidcraft.model.ship;

import dev.voidcraft.model.fault.FaultCode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The eight ship lifecycle states approved by ADR-0002 Decision D4.
 *
 * <p>The state names, the legal transitions, and what each state does with commands, jobs, and
 * physics frames are transcribed from that record rather than restated in prose. The transition
 * table is executable here so that adding a state means editing a table a test compares against
 * ADR-0002's diagram, not editing a diagram nothing reads.
 */
public enum ShipLifecycleState {

    /** No Voidcraft record exists for this structure. */
    UNTRACKED(JobPolicy.NONE, FaultCode.SHIP_UNKNOWN),

    /**
     * Identity minted or rehydrated, indexes not built yet. A newly loaded ship becomes
     * {@link #ACTIVE} only when an index build actually publishes.
     */
    DISCOVERED(JobPolicy.INDEX_BUILD_ONLY, FaultCode.LIFECYCLE_BUSY),

    /** Loaded and indexed: the only state that accepts commands, jobs, and physics frames. */
    ACTIVE(JobPolicy.SCHEDULED, null),

    /** Leaving ACTIVE; holds its final snapshot until the persistence write is acknowledged. */
    QUIESCING(JobPolicy.CANCELLED, FaultCode.SHIP_NOT_LOADED),

    /** Durably persisted after an inferred unload. */
    SUSPENDED(JobPolicy.NONE, FaultCode.SHIP_NOT_LOADED),

    /** A structural identity change is being resolved under an enforced deadline. */
    RECONCILING(JobPolicy.CANCELLED, FaultCode.LIFECYCLE_BUSY),

    /**
     * A persisted record with no matching structure, or a fatal-for-ship error. Refuses with
     * {@link FaultCode#SHIP_QUARANTINED} rather than {@link FaultCode#SHIP_NOT_LOADED}: the latter
     * is {@code TRANSIENT}, and a caller following the taxonomy would retry a quarantined ship
     * forever.
     */
    MISSING(JobPolicy.NONE, FaultCode.SHIP_QUARANTINED),

    /** Tombstoned; pruned after a bounded retention window. */
    RETIRED(JobPolicy.NONE, FaultCode.SHIP_QUARANTINED);

    private static final Map<ShipLifecycleState, Set<ShipLifecycleState>> SUCCESSORS = successors();

    private final JobPolicy jobPolicy;
    private final FaultCode commandRefusal;

    ShipLifecycleState(JobPolicy jobPolicy, FaultCode commandRefusal) {
        this.jobPolicy = jobPolicy;
        this.commandRefusal = commandRefusal;
    }

    private static Map<ShipLifecycleState, Set<ShipLifecycleState>> successors() {
        Map<ShipLifecycleState, Set<ShipLifecycleState>> map = new EnumMap<>(ShipLifecycleState.class);
        map.put(UNTRACKED, EnumSet.of(DISCOVERED));
        // ADR-0128: recovery fences a newly discovered hull before gameplay or ordinary physics can activate it.
        map.put(DISCOVERED, EnumSet.of(ACTIVE, MISSING, QUIESCING, RECONCILING));
        // ACTIVE -> RETIRED is in ADR-0002's diagram, but the record separately forbids retiring a
        // ship that is still in the loaded set: it was rediscovered with no state and crashed the
        // next solver phase. That guard is a runtime precondition on the transition, not a reason
        // to delete an edge the accepted diagram draws.
        map.put(ACTIVE, EnumSet.of(QUIESCING, RECONCILING, MISSING, RETIRED));
        map.put(QUIESCING, EnumSet.of(SUSPENDED, MISSING));
        map.put(SUSPENDED, EnumSet.of(DISCOVERED, RECONCILING, RETIRED));
        map.put(RECONCILING, EnumSet.of(ACTIVE, MISSING, RETIRED));
        map.put(MISSING, EnumSet.of(DISCOVERED, RETIRED));
        map.put(RETIRED, EnumSet.noneOf(ShipLifecycleState.class));
        map.replaceAll((state, set) -> Collections.unmodifiableSet(set));
        return Collections.unmodifiableMap(map);
    }

    /**
     * Whether the lifecycle fence described in ADR-0002 Decision D3 runs on a transition.
     *
     * <p>It runs on <i>every</i> departure from {@link #ACTIVE} and on no other transition. The
     * fence clears the physics command slot, discards the result ring, cancels in-flight jobs,
     * invalidates and acknowledges queued commands, and drops queued structure events, as one
     * operation rather than a checklist.
     *
     * @param from the state being left
     * @param to the state being entered
     * @return true when the transition must run the fence
     */
    public static boolean requiresLifecycleFence(ShipLifecycleState from, ShipLifecycleState to) {
        return from == ACTIVE && from.canTransitionTo(to);
    }

    /**
     * Whether this state admits operator, automation, NPC, and enemy commands.
     *
     * @return true only for {@link #ACTIVE}
     */
    public boolean acceptsCommands() {
        return this == ACTIVE;
    }

    /**
     * Whether physics result frames for this ship are ingested rather than rejected.
     *
     * @return true only for {@link #ACTIVE}
     */
    public boolean acceptsPhysicsFrames() {
        return this == ACTIVE;
    }

    /**
     * What this state does with asynchronous work.
     *
     * @return the job policy
     */
    public JobPolicy jobPolicy() {
        return jobPolicy;
    }

    /**
     * The reason a call against a ship in this state is refused.
     *
     * <p>Empty for {@link #ACTIVE}, which refuses nothing on lifecycle grounds. ADR-0006 forbids a
     * nullable return anywhere in the Ship API, and a state machine's "there is no refusal" is
     * exactly the case a null would be used for.
     *
     * @return the fault code, or empty for {@link #ACTIVE}
     */
    public Optional<FaultCode> commandRefusal() {
        return Optional.ofNullable(commandRefusal);
    }

    /**
     * The states this one may legally move to.
     *
     * @return an unmodifiable set, empty for {@link #RETIRED}
     */
    public Set<ShipLifecycleState> legalSuccessors() {
        return SUCCESSORS.get(this);
    }

    /**
     * Whether a transition is one ADR-0002 Decision D4 declares.
     *
     * @param target the state being entered
     * @return true when the transition is legal
     */
    public boolean canTransitionTo(ShipLifecycleState target) {
        return legalSuccessors().contains(target);
    }
}
