package dev.voidcraft.client.projectile;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The client's bounded record of what the server has said about guided weapons: each in-flight
 * round's latest known world position and velocity, plus the most recent causal moments (launch,
 * impact, miss, intercept) it was told about.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Fabric type — exactly like
 * {@code ShieldImpactEffects}, the ADR-0022/0023 precedent Issue #26's presentation pipeline
 * mirrors. That keeps the whole bounding policy unit-testable with no game running.
 *
 * <p><b>What this deliberately is not.</b> There is no renderer, no 3D model, and no HUD here, and
 * none is wired anywhere else either: a visual for a guided round is deferred follow-up work, named
 * in ADR-0036 Decision 1 rather than silently skipped. What this type exists for is the half that
 * cannot be deferred without making the server half vacuous — {@code
 * ServerPlayNetworking.canSend(player, CHANNEL)} is true only for a client that has declared a
 * receiver on that channel, so without a real client-side receiver holding real decoded state,
 * every launch, impact, miss, intercept, and snapshot broadcast reaches nobody at all.
 *
 * <p><b>What bounds the work.</b> Tracks are keyed by the projectile's visual id and capped at
 * {@link #MAX_TRACKS}; when the cap is reached the least recently updated track is dropped, so a
 * client watching a large engagement holds a bounded set rather than one entry per round ever seen.
 * Causal events are a fixed-length ring of {@link #MAX_RECENT_EVENTS}. Neither bound depends on how
 * long a round stays in flight or on how many ships are fighting.
 *
 * <p><b>What it may not do.</b> Nothing here decides whether a launch, impact, miss, or intercept
 * happened, or where: all of it arrives already committed by the server. This type only remembers
 * what it was told, and forgets in a bounded way.
 *
 * <p>Single-threaded by contract, exactly like {@code ShieldImpactEffects}: the client thread owns
 * an instance. It is not synchronized, and a caller on another thread must hand the work over
 * rather than lock it.
 */
public final class ProjectileTracks {

    /**
     * The most in-flight rounds a client remembers a position for at once.
     *
     * <p>Comfortably above what one visible engagement plausibly produces inside {@code
     * ProjectileBroadcast.INTEREST_RADIUS_METRES}, and far below {@code
     * ProjectileRegistry.DEFAULT_CAPACITY} (2048), which is a server-wide bound across every
     * dimension rather than a per-observer one.
     */
    public static final int MAX_TRACKS = 256;

    /** How many recent causal moments are kept. A fixed ring, oldest dropped first. */
    public static final int MAX_RECENT_EVENTS = 64;

    /**
     * Access-ordered so the eviction below drops the least recently updated track rather than the
     * one that happened to be created first — a round still being snapshotted every few ticks must
     * not be evicted ahead of one whose sender went silent.
     */
    private final Map<Long, Track> tracks = new LinkedHashMap<>(16, 0.75f, true);

    private final Deque<CausalEvent> recentEvents = new ArrayDeque<>();

    /**
     * Records one periodic in-flight trajectory update.
     *
     * <p>Non-finite coordinates are dropped rather than stored. The decode this feeds is defensive
     * by design (see {@code ProjectileClientNetworking}), and a client that quietly draws nothing is
     * a far better failure than one that poisons its own state from a malformed payload.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param worldX the world-space x
     * @param worldY the world-space y
     * @param worldZ the world-space z
     * @param velocityX the world-space velocity x, in metres per tick
     * @param velocityY the world-space velocity y, in metres per tick
     * @param velocityZ the world-space velocity z, in metres per tick
     * @return true when the update was stored
     */
    public boolean observeSnapshot(
            long projectileVisualId,
            double worldX,
            double worldY,
            double worldZ,
            float velocityX,
            float velocityY,
            float velocityZ) {
        if (!finite(worldX, worldY, worldZ) || !finite(velocityX, velocityY, velocityZ)) {
            return false;
        }
        tracks.put(projectileVisualId, new Track(
                projectileVisualId, worldX, worldY, worldZ, velocityX, velocityY, velocityZ));
        enforceTrackCap();
        return true;
    }

    /**
     * Records one committed causal moment, and moves the named round's track to where the moment
     * happened.
     *
     * <p>Whether the moment <em>ends</em> a flight is deliberately not decided here: the event kind
     * arrives as a raw wire ordinal (the same way {@code ShieldImpactPacket} carries region and
     * severity ordinals), and the module that owns that wire enum is the one that knows which of
     * its members are terminal. That module calls {@link #forget} for those.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param eventKindOrdinal the committed wire event kind's ordinal, stored verbatim
     * @param worldX the world-space x the moment happened at
     * @param worldY the world-space y the moment happened at
     * @param worldZ the world-space z the moment happened at
     * @return true when the moment was stored
     */
    public boolean observeEvent(
            long projectileVisualId, int eventKindOrdinal, double worldX, double worldY, double worldZ) {
        if (!finite(worldX, worldY, worldZ)) {
            return false;
        }
        recentEvents.addLast(new CausalEvent(projectileVisualId, eventKindOrdinal, worldX, worldY, worldZ));
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.removeFirst();
        }
        Track existing = tracks.get(projectileVisualId);
        if (existing != null) {
            tracks.put(projectileVisualId, new Track(
                    projectileVisualId, worldX, worldY, worldZ,
                    existing.velocityX(), existing.velocityY(), existing.velocityZ()));
        }
        return true;
    }

    /**
     * Drops one round's track, for a moment that ended its flight.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     */
    public void forget(long projectileVisualId) {
        tracks.remove(projectileVisualId);
    }

    /**
     * One round's latest known position and velocity.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @return the track, empty when nothing is known about that round
     */
    public Optional<Track> track(long projectileVisualId) {
        return Optional.ofNullable(tracks.get(projectileVisualId));
    }

    /**
     * Every round a position is currently known for, least recently touched first — the same order
     * {@link #MAX_TRACKS} eviction consumes.
     *
     * @return the live tracks, never null
     */
    public List<Track> tracks() {
        return List.copyOf(tracks.values());
    }

    /**
     * The recent causal moments, oldest first.
     *
     * @return at most {@link #MAX_RECENT_EVENTS} entries, never null
     */
    public List<CausalEvent> recentEvents() {
        return List.copyOf(recentEvents);
    }

    /**
     * How many rounds a position is currently known for.
     *
     * @return the live track count, never above {@link #MAX_TRACKS}
     */
    public int trackCount() {
        return tracks.size();
    }

    /**
     * Drops everything.
     *
     * <p>Called on disconnect and on joining a world, exactly like {@code
     * ShieldImpactEffects.clear}: a reconnecting client must not keep a trajectory anchored to a
     * projectile id the server may have re-minted while it was away.
     */
    public void clear() {
        tracks.clear();
        recentEvents.clear();
    }

    private void enforceTrackCap() {
        Iterator<Map.Entry<Long, Track>> oldestFirst = tracks.entrySet().iterator();
        while (tracks.size() > MAX_TRACKS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    private static boolean finite(double a, double b, double c) {
        return Double.isFinite(a) && Double.isFinite(b) && Double.isFinite(c);
    }

    /**
     * One round's latest known trajectory.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param worldX the world-space x
     * @param worldY the world-space y
     * @param worldZ the world-space z
     * @param velocityX the world-space velocity x, in metres per tick
     * @param velocityY the world-space velocity y, in metres per tick
     * @param velocityZ the world-space velocity z, in metres per tick
     */
    public record Track(
            long projectileVisualId,
            double worldX,
            double worldY,
            double worldZ,
            float velocityX,
            float velocityY,
            float velocityZ) {
    }

    /**
     * One committed causal moment, held verbatim.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param eventKindOrdinal the wire event kind's ordinal, exactly as it arrived
     * @param worldX the world-space x the moment happened at
     * @param worldY the world-space y the moment happened at
     * @param worldZ the world-space z the moment happened at
     */
    public record CausalEvent(
            long projectileVisualId, int eventKindOrdinal, double worldX, double worldY, double worldZ) {
    }
}
