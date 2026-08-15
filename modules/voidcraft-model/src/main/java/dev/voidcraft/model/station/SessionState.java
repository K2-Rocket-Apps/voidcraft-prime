package dev.voidcraft.model.station;

/**
 * The lifecycle of one station session incarnation.
 *
 * <p>A session is suspended rather than closed when the operator is momentarily gone — dead and
 * awaiting respawn, or a link that has not yet missed its timeout — because the distinction is
 * what lets a reconnect restore a seat without letting a corpse keep the stick. A suspended
 * session holds no lease: suspension is exactly when the lease is released.
 */
public enum SessionState {

    /** Live: may hold leases and submit commands. */
    OPEN,

    /** Present but not in command: leases released, submissions refused, seat remembered. */
    SUSPENDED,

    /** Gone: removed from every index. A later connect mints a new incarnation. */
    CLOSED
}
