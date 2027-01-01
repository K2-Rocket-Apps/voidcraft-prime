package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.State;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Whose warp this player's own is. Trips are numbered ship by ship, so a record means nothing without the ship it is
 * about: with two ships near each other the records of one were judged against the trip of the other, thrown away as
 * old ones, and still sounded, four times a second.
 *
 * <p>One ship is followed at a time: the one whose busy record they were last told, which is the one they are aboard,
 * or through a jump the one that took them along. Another ship's record takes over only when they are aboard her, or
 * when the one followed is not busy; a record saying a drive is at rest never takes over from a busy one. The server
 * ends a follow by releasing the player ({@link #released}); and in case nothing more is heard at all, a busy follow
 * not renewed for {@link #LEASE_SECONDS} of the server's seconds lapses ({@link #lapsed}). Pure; the client thread's.
 */
public final class WarpFollow {

    /**
     * How many of the server's seconds a busy ship may go unheard of before her warp is no longer this player's: she
     * reports four times a second, so eight is a server that has lost her. They are the server's own seconds (its
     * time of day, sent once a second, {@link #serverSecond}), not the client's ticks: a server that stalls, or a game
     * paused with its single-player server, sends neither, and lapses nothing (review, 2026-12-28).
     */
    public static final int LEASE_SECONDS = 8;
    private static final long NONE = -1;

    /** What a record is to this player. */
    public enum Said {
        /** About another ship than theirs: not for them. */
        OTHER,
        /** About the ship they are with. */
        HERS,
        /** The first about a ship they have come aboard. */
        BOARDED
    }

    private long ship = NONE;
    private boolean busy;
    private int unheard;
    private final Map<Long, Warp.Group> pending = new LinkedHashMap<>();

    /**
     * A crew record arrived.
     *
     * @param about the ship it is about, by the id the client knows her by
     * @param state the state it tells of
     * @param aboard the ship the player is aboard, or null
     * @return what it is to them
     */
    public Said hear(long about, State state, Long aboard) {
        Objects.requireNonNull(state, "state");
        boolean same = about == ship;
        if (!same) {
            if (aboard != null && aboard != about) {
                // Aboard another ship: that one's is theirs.
                return Said.OTHER;
            }
            if (aboard == null && ship != NONE && (busy || !busy(state))) {
                // Aboard nothing they can see, and theirs is busy, or this one's drive is at rest: theirs is kept.
                return Said.OTHER;
            }
        }
        ship = about;
        busy = busy(state);
        unheard = 0;
        return same ? Said.HERS : Said.BOARDED;
    }

    /**
     * The server says a ship's warp is no longer this player's.
     *
     * @param about the ship
     * @return whether it was the one followed, whose picture, strip and sound must now end
     */
    public boolean released(long about) {
        pending.remove(about);
        if (about != ship || ship == NONE) {
            return false;
        }
        stopFollowing();
        return true;
    }

    /** The server has sent its time of day: one of its seconds has gone by. */
    public void serverSecond() {
        if (ship != NONE && busy) {
            unheard++;
        }
    }

    /**
     * @return whether the busy ship followed has gone unheard of for more than {@link #LEASE_SECONDS} of the server's
     *     seconds, and is let go now (once)
     */
    public boolean lapsed() {
        if (ship == NONE || !busy || unheard <= LEASE_SECONDS) {
            return false;
        }
        forget();
        return true;
    }

    /** @return the ship followed, -1 for none */
    public long ship() {
        return ship;
    }

    /** A stalled server sends no time messages. Wall time alone cannot invalidate a live crew lease. */
    boolean confirmed() {
        return ship != NONE && busy && unheard <= LEASE_SECONDS;
    }

    /** A formation may arrive just before the first progress packet of a new ship. */
    public void group(Warp.Group group, WarpVisuals visuals) {
        if (group.ship() == ship) {
            visuals.grouped(group);
            return;
        }
        pending.remove(group.ship());
        if (pending.size() >= WarpSightings.MAX) {
            pending.remove(pending.keySet().iterator().next());
        }
        pending.put(group.ship(), group);
    }

    /** Apply only after the crew's previous trip has been cleared and this one's progress accepted. */
    public void accepted(WarpVisuals visuals) {
        Warp.Group group = pending.remove(ship);
        if (group != null) {
            visuals.grouped(group);
        }
    }

    /** Leave this world or connection with no pending formation data. */
    public void forget() {
        pending.clear();
        stopFollowing();
    }

    private void stopFollowing() {
        ship = NONE;
        busy = false;
        unheard = 0;
    }

    private static boolean busy(State state) {
        return state != State.IDLE && state != State.QUARANTINED;
    }
}
