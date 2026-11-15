package dev.voidcraft.bootstrap.match;

import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where each match ship stands against the arena's play volume (Issue #315, ADR-0124 D4): inside it, within
 * {@link MatchArena#edgeWarning()} of its edge, or outside it, and for how long. A ship outside for
 * {@link MatchArena#outOfBoundsTicks()} counts as out of the fight, as a mission-killed ship does, until she is back
 * inside: the owner's ruling for the rule #311 left open. Her own ADR-0121 combat status is not touched; the match
 * reads this alongside it.
 *
 * <p>A ship's position is her plate's centre, which every match hull is built round. Pure: the runtime hands in a
 * position and a tick, at most four ships a tick, and acts on what changed.
 */
final class MatchBounds {

    /** Where a ship stands against the volume. */
    enum Zone {
        INSIDE, NEAR_EDGE, OUTSIDE
    }

    /** What one reading changed. */
    enum Change {
        /** Nothing worth telling anyone. */
        NONE,
        /** She came within the edge warning. */
        NEARING_EDGE,
        /** She left the volume; the grace has started. */
        LEFT,
        /** The grace ran out: she counts as out of the fight. */
        COUNTED_OUT,
        /** She is back inside (from outside, counted out or not). */
        RETURNED
    }

    private static final class Track {
        Zone zone = Zone.INSIDE;
        long outsideSince = -1;
        boolean out;
        double depth;
    }

    private final MatchArena arena;
    private final Map<String, Track> ships = new HashMap<>();

    MatchBounds(MatchArena arena) {
        this.arena = Objects.requireNonNull(arena, "arena");
    }

    /**
     * Reads one ship's position.
     *
     * @param ship her match name
     * @param at her plate centre in the world
     * @param now the Voidcraft tick
     * @return what changed
     */
    Change read(String ship, WorldPoint at, long now) {
        Track track = ships.computeIfAbsent(ship, ignored -> new Track());
        double depth = arena.depthInside(at);
        track.depth = depth;
        Zone zone = depth < 0 ? Zone.OUTSIDE : depth < arena.edgeWarning() ? Zone.NEAR_EDGE : Zone.INSIDE;
        Zone was = track.zone;
        track.zone = zone;
        if (zone == Zone.OUTSIDE) {
            if (was != Zone.OUTSIDE) {
                track.outsideSince = now;
                return Change.LEFT;
            }
            if (!track.out && now - track.outsideSince >= arena.outOfBoundsTicks()) {
                track.out = true;
                return Change.COUNTED_OUT;
            }
            return Change.NONE;
        }
        if (was == Zone.OUTSIDE) {
            track.outsideSince = -1;
            track.out = false;
            return Change.RETURNED;
        }
        return zone == Zone.NEAR_EDGE && was == Zone.INSIDE ? Change.NEARING_EDGE : Change.NONE;
    }

    /**
     * @param ship her match name
     * @return her zone at her last reading
     */
    Zone zone(String ship) {
        Track track = ships.get(ship);
        return track == null ? Zone.INSIDE : track.zone;
    }

    /**
     * @param ship her match name
     * @return whether she counts as out of the fight for being outside the volume
     */
    boolean countedOut(String ship) {
        Track track = ships.get(ship);
        return track != null && track.out;
    }

    /**
     * @param ship her match name
     * @param now the Voidcraft tick
     * @return how long she has been outside, while she is
     */
    Optional<Long> outsideFor(String ship, long now) {
        Track track = ships.get(ship);
        return track == null || track.zone != Zone.OUTSIDE ? Optional.empty() : Optional.of(now - track.outsideSince);
    }

    /**
     * @param ship her match name
     * @return metres inside the volume at her last reading, negative outside
     */
    double depth(String ship) {
        Track track = ships.get(ship);
        return track == null ? Double.NaN : track.depth;
    }
}
