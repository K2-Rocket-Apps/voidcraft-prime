package dev.voidcraft.model.fault;

/**
 * Every way a Ship API call can fail without the caller having made a programming error.
 *
 * <p>The split matters and ADR-0006 is explicit about it. A <b>fault</b> is a recoverable outcome
 * the caller is expected to handle: the ship is not loaded, the handle is stale, the region is not
 * resident. It is returned as a {@link ShipResult}. A <b>contract violation</b> — reading
 * kinematics from the physics thread, committing a mutation outside phase P8, submitting a force
 * the caller built out of a NaN — is a defect in the caller and is thrown as a
 * {@link ShipApiContractViolation}. Returning a fault for a defect would let the defect ship.
 *
 * <p>Every code declares a {@link FaultClass}, which is what ADR-0002 Decision D4 requires.
 */
public enum FaultCode {

    /** The ship has no live structure right now: suspended, quiescing, missing, or retired. */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /** The ship is discovered or reconciling; its indexes or identity are not settled yet. */
    LIFECYCLE_BUSY(FaultClass.TRANSIENT),

    /** The handle names an incarnation that has ended. Re-resolve the key and try again. */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /** No physics result has been ingested for this ship in this tick's fixed view. */
    PHYSICS_VIEW_UNAVAILABLE(FaultClass.TRANSIENT),

    /** The requested block region is not resident, so answering would require loading chunks. */
    REGION_NOT_RESIDENT(FaultClass.TRANSIENT),

    /** The snapshot the caller passed is older than the view this tick was fixed at. */
    SNAPSHOT_STALE(FaultClass.TRANSIENT),

    /** No Voidcraft record exists for that key at all. */
    SHIP_UNKNOWN(FaultClass.DEGRADED),

    /** The request exceeds the port's declared bound; split it or index it instead. */
    REQUEST_TOO_LARGE(FaultClass.DEGRADED),

    /** No adapter on this deployment provides the capability. */
    CAPABILITY_UNAVAILABLE(FaultClass.DEGRADED),

    /** The query names a different dimension from the one the ship is in. */
    DIMENSION_MISMATCH(FaultClass.DEGRADED),

    /**
     * The ship's transform reports a scale other than exactly one. Nothing has measured how a
     * scaled Valkyrien Skies ship reports mass, inertia, or force, so ADR-0006 quarantines the ship
     * rather than computing hit positions and thrust from a guess.
     */
    UNSUPPORTED_SHIP_SCALE(FaultClass.FATAL_FOR_SHIP),

    /** Two structures claim one Voidcraft key. */
    IDENTITY_COLLISION(FaultClass.FATAL_FOR_SHIP),

    /** The adapter returned a value its contract forbids, such as a non-finite transform. */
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
