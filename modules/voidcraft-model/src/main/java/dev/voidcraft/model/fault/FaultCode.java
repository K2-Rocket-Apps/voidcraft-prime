package dev.voidcraft.model.fault;

/**
 * Every way a Ship API call can fail without the caller having made a programming error.
 *
 * <p>The split matters and ADR-0006 is explicit about it. A <b>fault</b> is a recoverable outcome
 * the caller is expected to handle: the ship is not loaded, the handle is stale, the region is not
 * resident. It is returned as a {@link ShipResult}. A <b>contract violation</b> — committing a
 * mutation outside phase P8, publishing a frame version that does not advance — is a defect in the
 * caller and is thrown as a {@link ShipApiContractViolation}. Returning a fault for a defect would
 * let the defect ship.
 *
 * <p>Every code declares a {@link FaultClass}, which is what ADR-0002 Decision D4 requires, and
 * <b>every code names the operations that produce it</b>. A code no operation can return is a
 * placeholder, so the set is pinned by a test and adding one is a deliberate edit.
 */
public enum FaultCode {

    /**
     * The ship is quiescing or suspended: it has no live structure right now but is expected back.
     *
     * <p>Produced by every port that takes a {@code ShipHandle}.
     */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /**
     * The ship is discovered or reconciling; its indexes or its identity are not settled yet.
     *
     * <p>Produced by every port that takes a {@code ShipHandle}.
     */
    LIFECYCLE_BUSY(FaultClass.TRANSIENT),

    /**
     * The handle names an incarnation that has ended. Re-resolve the key and try again.
     *
     * <p>Produced by every port that takes a {@code ShipHandle}.
     */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /**
     * No physics result has been ingested for this ship in this tick's fixed view.
     *
     * <p>Produced by {@code ShipStatePort.kinematicsOf}.
     */
    PHYSICS_VIEW_UNAVAILABLE(FaultClass.TRANSIENT),

    /**
     * The requested block region is not resident, so answering would require loading chunks — and
     * ADR-0002's guarantee G8 forbids a phase from blocking on I/O.
     *
     * <p>Produced by {@code ShipBlockPort.sample}, {@code sampleRegion}, and {@code extentOf}.
     */
    REGION_NOT_RESIDENT(FaultClass.TRANSIENT),

    /**
     * No Voidcraft record exists for that key at all.
     *
     * <p>Produced by {@code ShipDirectory.resolve} and {@code stateOf}.
     */
    SHIP_UNKNOWN(FaultClass.DEGRADED),

    /**
     * The ship is missing or retired: quarantined after a fatal error, or tombstoned.
     *
     * <p>Distinct from {@link #SHIP_NOT_LOADED} because that one is {@code TRANSIENT} and this one
     * is not. A caller that retried a quarantined ship on the strength of a transient code would
     * retry it forever; ADR-0002 Decision D4 puts fatal-for-ship errors in {@code MISSING} and
     * expects the subsystem to stand down for that ship rather than keep asking.
     *
     * <p>Produced by every port that takes a {@code ShipHandle}.
     */
    SHIP_QUARANTINED(FaultClass.DEGRADED),

    /**
     * The request exceeds the port's declared bound; split it or index it instead.
     *
     * <p>Produced by {@code ShipBlockPort.sampleRegion} and {@code ShipLocatorPort.shipsIntersecting}.
     */
    REQUEST_TOO_LARGE(FaultClass.DEGRADED),

    /**
     * The ship's transform reports a scale other than exactly one. Nothing has measured how a
     * scaled Valkyrien Skies ship reports mass, inertia, or force, so ADR-0006 quarantines the ship
     * rather than computing hit positions and thrust from a guess.
     *
     * <p>Produced by {@code ShipStatePort.frameOf}.
     */
    UNSUPPORTED_SHIP_SCALE(FaultClass.FATAL_FOR_SHIP),

    /**
     * Two structures claim one Voidcraft key.
     *
     * <p>Produced by {@code ShipDirectory.resolve}, raised by the adapter that mints keys.
     */
    IDENTITY_COLLISION(FaultClass.FATAL_FOR_SHIP),

    /**
     * The adapter returned a value its contract forbids, such as a non-finite transform component
     * or kinematics naming a different ship from the frame that carried them.
     *
     * <p>Produced by any adapter-backed port.
     */
    ADAPTER_CONTRACT_BROKEN(FaultClass.FATAL_FOR_SHIP);

    private final FaultClass faultClass;

    FaultCode(FaultClass faultClass) {
        this.faultClass = faultClass;
    }

    /**
     * How this fault must be handled.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return faultClass;
    }
}
