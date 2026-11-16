package dev.voidcraft.adapter.fabric.space;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What {@code /voidcraftdev space ...} asks of the space runtime, as plain display lines.
 *
 * <p>The commands live in {@code adapter-fabric}, which may not see domain types, so the runtime in
 * {@code voidcraft-bootstrap} answers in strings. An implementation returns an empty list for a
 * question when space is not running, and the command says so.
 */
public interface SpaceDiagnostics {

    /** @return the runtime's own cost, the sky bytes it queued, the server's tick time and heap */
    List<String> stats();

    /** @return one line confirming the stats window was reset */
    List<String> resetStats();

    /** @return what the content is: counts, the pinned generation, the fingerprint, the cell cache */
    List<String> contentStatus();

    /** @return what re-reading the operator's content file did */
    List<String> contentReload();

    /**
     * @param x the asking position's x
     * @param y the asking position's y
     * @param z the asking position's z
     * @param radiusMetres how far to look
     * @param limit the most objects to list
     * @param asPlayer the online player who asked, whose own discoveries and aboard ship decide what is told; empty
     *     for a console, which has discovered nothing and is aboard nothing
     * @return the content objects around the position, nearest first, with LOD and why each is or is
     *     not told to an observer there
     */
    List<String> objectsNear(double x, double y, double z, int radiusMetres, int limit, Optional<UUID> asPlayer);

    /**
     * @param key {@code namespace:path} of a region, type, curated object or procedural object
     * @param x the asking position's x
     * @param y the asking position's y
     * @param z the asking position's z
     * @return what the server knows about the key, or why it names nothing
     */
    List<String> inspect(String key, double x, double y, double z);

    /**
     * @param x the asking position's x
     * @param y the asking position's y
     * @param z the asking position's z
     * @return every celestial body as the sky draws it: its frame and turn at this tick, what it looks like and at
     *     what level of detail from the position, and whether its look was admitted or refused (Issue #40)
     */
    default List<String> bodies(double x, double y, double z) {
        return List.of();
    }

    /**
     * @return what activation is doing: the objects held and why, the caps against what is used, the placer, the
     *     count of each cause and the last events
     */
    List<String> activity();

    /**
     * @param key {@code namespace:path} of an object
     * @return one line saying how much of the object's blueprint the world holds, read only
     */
    List<String> verify(String key);

    /**
     * @param player the name of an online player, or empty for everyone
     * @return who has discovered what, and what the durable cap has refused (Issue #38 slice 3)
     */
    List<String> discoveries(String player);

    /** @return each declared vessel: its binding, whether the ship resolves and where, and who can see it */
    List<String> vessels();

    /**
     * Bind a declared vessel to a ship that exists now.
     *
     * @param key {@code namespace:path} of the vessel
     * @param ship the number {@code ship list} prints
     * @return what happened, or why it was refused
     */
    List<String> bindVessel(String key, long ship);

    /**
     * @param key {@code namespace:path} of the vessel
     * @return whether a binding was removed
     */
    List<String> unbindVessel(String key);

    /**
     * @return each vessel content builds from a template: its revision, state, cause and ship, and the counters
     *     (Issue #414)
     */
    List<String> vesselSpawns();

    /**
     * Delete the ship a built vessel's label finds, write the vessel REMOVED, and unbind it (Issue #414).
     *
     * @param key {@code namespace:path} of the vessel
     * @param revision the revision to remove (an old one whose declaration was replaced), or 0 for the declared one
     * @return what was done, or why it was refused
     */
    List<String> despawnVessel(String key, int revision);
}
