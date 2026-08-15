package dev.voidcraft.model.station;

import java.util.Objects;

/**
 * The identity of one live station session: a transport session and the incarnation it is on.
 *
 * <p>ADR-0002 Decision D5 requires both halves. Reconnecting mints a new incarnation, invalidates
 * everything the previous one queued, and revokes the previous incarnation's leases — "a lease is
 * control of a live station, not an account property". Keying leases on the actor alone would
 * hand a reconnecting client the lease its dead socket still nominally held, which is the exact
 * defect that record calls out.
 *
 * @param session the transport session id, positive
 * @param incarnation the connect generation within that session, positive
 */
public record SessionKey(long session, long incarnation) {

    public SessionKey {
        if (session <= 0L) {
            throw new IllegalArgumentException("session id must be positive, got " + session);
        }
        if (incarnation <= 0L) {
            throw new IllegalArgumentException("incarnation must be positive, got " + incarnation);
        }
    }

    /**
     * The next incarnation of the same transport session, which a reconnect mints.
     *
     * @return the successor key
     */
    public SessionKey reconnected() {
        return new SessionKey(session, Math.addExact(incarnation, 1L));
    }

    /**
     * Whether two keys name the same transport session, whatever their incarnations.
     *
     * @param other the key to compare against
     * @return true when the session ids match
     */
    public boolean sameSession(SessionKey other) {
        Objects.requireNonNull(other, "other");
        return session == other.session;
    }

    @Override
    public String toString() {
        return "session#" + session + "/" + incarnation;
    }
}
