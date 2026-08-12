package dev.voidcraft.model.time;

import java.util.Objects;

/**
 * The token a client echoes to say which picture of a ship it was looking at when it acted.
 *
 * <p>ADR-0002 deferred its stage 8 command-freshness check to this issue together with the client
 * contract it depends on, and bound the design: the version must move "only when a command is
 * applied or structure changes — never when a solver rewrites a derived value — within a declared
 * staleness window". {@link ControlVersionCause} enforces the first half and
 * {@link #acceptsEcho(ControlVersion, ControlVersion, long)} the second.
 *
 * <p>ADR-0006 specifies this token and does <b>not</b> switch stage 8 on. The check requires the
 * token to be replicated to clients and persisted across restarts, and ADR-0002 requires its
 * scenario to be driven only by wire payloads. Issue #8 owns the save schema and Issue #49 owns the
 * replication; until both exist, enabling the check would repeat exactly the mistake ADR-0002
 * deleted — a freshness gate that passes only because a test helper read the value out of the
 * server.
 *
 * @param value the version, non-negative and only ever increasing for a given ship
 */
public record ControlVersion(long value) {

    /** The version a ship's control state has before anything has moved it. */
    public static final ControlVersion INITIAL = new ControlVersion(0L);

    public ControlVersion {
        if (value < 0L) {
            throw new IllegalArgumentException("control version must not be negative, got " + value);
        }
    }

    /**
     * Advance the version for one of the two permitted causes.
     *
     * <p>There is no overload that takes no cause. A solver that wanted to advance this version
     * would have to invent a constant for itself, which is a reviewable change to
     * {@link ControlVersionCause} rather than a line inside a solve loop.
     *
     * @param cause why the version is moving
     * @return the next version
     */
    public ControlVersion advancedBy(ControlVersionCause cause) {
        Objects.requireNonNull(cause, "cause");
        return new ControlVersion(Math.addExact(value, 1L));
    }

    /**
     * Whether a client's echoed version is fresh enough to act on.
     *
     * <p>An echo from the future is refused outright: a client cannot have seen a version the
     * server has not published, so the value was guessed or forged. An echo from the past is
     * accepted while it is within the window, because every real client is at least one tick behind
     * and rejecting that would reject ordinary play.
     *
     * @param current the server's current control version for the ship
     * @param echoed the version the client claims it acted on
     * @param windowVersions how many versions of staleness are tolerated; non-negative
     * @return true when the command may proceed past stage 8
     */
    public static boolean acceptsEcho(ControlVersion current, ControlVersion echoed, long windowVersions) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(echoed, "echoed");
        if (windowVersions < 0L) {
            throw new IllegalArgumentException("staleness window must not be negative, got " + windowVersions);
        }
        if (echoed.value > current.value) {
            return false;
        }
        return current.value - echoed.value <= windowVersions;
    }
}
