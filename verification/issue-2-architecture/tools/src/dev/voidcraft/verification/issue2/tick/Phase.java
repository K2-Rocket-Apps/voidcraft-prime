package dev.voidcraft.verification.issue2.tick;

/**
 * The approved Voidcraft server tick phases from ADR-0002, Decision D2.
 *
 * <p>Every phase runs once per Minecraft server tick, in this order, on the
 * server thread. The enum order is the contract; the harness refuses to enter a
 * phase out of sequence.</p>
 *
 * <p>Revision 2 moved lifecycle reconciliation to the front. In revision 1 the
 * loaded-set reconciliation ran after physics ingestion and command validation,
 * which left one whole tick in which a ship that had already disappeared could
 * still have a physics frame applied and a command accepted. All three
 * independent reviews found that window.</p>
 */
public enum Phase {

    /**
     * Reconcile the Valkyrien Skies loaded set, apply lifecycle transitions and
     * deadlines, and run the lifecycle fence for every ship leaving ACTIVE.
     * Nothing else in the tick may observe a lifecycle state this phase has not
     * already settled.
     */
    P0_RECONCILE_LIFECYCLE,

    /** Drain the physics result mailbox and reject stale or unowned frames. */
    P1_INGEST_PHYSICS_RESULTS,

    /** Apply block and dimension notifications; mark derived regions dirty. */
    P2_APPLY_STRUCTURE_EVENTS,

    /** Validate queued operator commands against settled lifecycle and structure. */
    P3_INGEST_COMMANDS,

    /** Publish completed topology jobs whose region version still matches, then schedule work. */
    P4_PUBLISH_TOPOLOGY,

    /** Solve generation, storage, routing, allocation, heat, and coolant for the active working set. */
    P5_SOLVE_POWER,

    /** Solve propulsion, shields, life support, sensors, navigation, and weapon readiness. */
    P6_SOLVE_SYSTEMS,

    /** Resolve interactions into atomic mutation plans admitted within the commit budget. */
    P7_RESOLVE_INTERACTIONS,

    /** Commit admitted plans, invalidate topology, append causal journal entries, move lifecycle. */
    P8_COMMIT,

    /** Derive per-observer replication from committed state and this tick's journal. */
    P9_DERIVE_REPLICATION,

    /** Enqueue persistence, publish the physics command frame, publish metrics, trim the journal. */
    P10_PERSIST_AND_PUBLISH;

    /**
     * Structural state is blocks, component existence and health, and topology.
     * Freezing it from P3 through P7 is what makes command validation, the
     * solvers, and asynchronous topology publication agree on one view.
     */
    public boolean allowsStructuralMutation() {
        return this == P2_APPLY_STRUCTURE_EVENTS || this == P8_COMMIT;
    }

    /** System state is power allocation, shield charge, heat, and similar per-tick values. */
    public boolean allowsSystemMutation() {
        return this == P5_SOLVE_POWER || this == P6_SOLVE_SYSTEMS || this == P8_COMMIT;
    }

    /** Lifecycle moves only where the tick can fence everything that depends on it. */
    public boolean allowsLifecycleTransition() {
        return this == P0_RECONCILE_LIFECYCLE || this == P8_COMMIT;
    }

    public boolean allowsJournalAppend() {
        return ordinal() <= P8_COMMIT.ordinal();
    }

    public Phase next() {
        Phase[] all = values();
        return this == all[all.length - 1] ? null : all[ordinal() + 1];
    }
}
