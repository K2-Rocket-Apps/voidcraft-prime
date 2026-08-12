package dev.voidcraft.model.thread;

/**
 * The eleven server tick phases approved by ADR-0002 Decision D2.
 *
 * <p>Each runs once per Minecraft server tick, in this order, on the server thread, from a single
 * {@code END_SERVER_TICK} hook. Ship API operations that are legal only in particular phases say so
 * with {@link CalledIn}, which is how "structure is frozen from P3 through P7" reaches a caller who
 * is reading a method signature rather than a decision record.
 */
public enum TickPhase {

    /** Reconcile the loaded set, apply transitions and deadlines, run the lifecycle fence. */
    P0_RECONCILE_LIFECYCLE,

    /** Drain the result mailbox, reject stale frames, fix the tick's physics view. */
    P1_INGEST_PHYSICS_RESULTS,

    /** Apply block and dimension notifications; mark derived regions dirty. */
    P2_APPLY_STRUCTURE_EVENTS,

    /** Validate player, automation, NPC, and enemy commands against settled state. */
    P3_INGEST_COMMANDS,

    /** Publish completed bounded topology jobs, then schedule work for dirty regions. */
    P4_PUBLISH_TOPOLOGY,

    /** Generation, storage, routing, allocation, heat, coolant. */
    P5_SOLVE_POWER,

    /** Propulsion, shields, life support, sensors, navigation, weapon readiness. */
    P6_SOLVE_SYSTEMS,

    /** Resolve hits and hazards into atomic mutation plans; commit nothing. */
    P7_RESOLVE_INTERACTIONS,

    /** Commit admitted plans, invalidate topology, append journal entries, move lifecycle. */
    P8_COMMIT,

    /** Build per-observer deltas and events from committed state only. */
    P9_DERIVE_REPLICATION,

    /** Enqueue persistence, publish the physics command frame, publish metrics. */
    P10_PERSIST_AND_PUBLISH;

    /**
     * This phase's number in the ADR-0002 table.
     *
     * @return zero for P0 through ten for P10
     */
    public int phaseNumber() {
        return ordinal();
    }
}
