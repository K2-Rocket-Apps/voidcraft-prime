package dev.voidcraft.client.projectile;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The client's bounded record of what the server has said about guided weapons: each in-flight
 * round's two most recent authoritative samples, and the most recent causal moments (launch,
 * impact, miss, intercept) it was told about — plus the one policy that turns those samples into
 * a smooth drawn position between them.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Fabric type — exactly like
 * {@code ShieldImpactEffects}, the ADR-0022/0023 precedent Issue #26's presentation pipeline
 * mirrors. That keeps the whole bounding and interpolation policy unit-testable with no game
 * running.
 *
 * <p><b>Why interpolate at all.</b> {@code ProjectileSystem.SNAPSHOT_INTERVAL_TICKS} snapshots each
 * round every {@link #EXPECTED_CADENCE_TICKS} ticks, phase-staggered per round, so drawn raw a
 * torpedo would hop 200 ms of travel at a time. Issue #152 makes the client draw a smooth curve
 * between authoritative samples without ever inventing one: a round is drawn one cadence
 * <em>behind</em> its latest sample, moving from the previous sample toward the latest over exactly
 * the cadence the server sends at, so that when the next snapshot lands on time the drawn position
 * has just reached the sample it now continues from.
 *
 * <p><b>The policy, in full.</b> With {@code age} the client ticks (plus partial tick) since the
 * latest sample arrived:
 *
 * <ul>
 *   <li><b>Interpolating</b> ({@code age < EXPECTED_CADENCE_TICKS}, two samples held): the drawn
 *       position moves linearly from the previous sample to the latest; the heading turns from the
 *       previous velocity to the latest.
 *   <li><b>Extrapolating</b> (past the expected next arrival, for at most
 *       {@link #MAX_EXTRAPOLATION_TICKS}): the drawn position continues from the latest sample
 *       along its own velocity. A late snapshot is the normal reason to be here.
 *   <li><b>Holding</b> (beyond that): the drawn position stops. A round whose sender has gone
 *       silent — it left {@code ProjectileBroadcast.INTEREST_RADIUS_METRES}, or the connection
 *       stalled — stops rather than flying on forever, holds for {@link #HOLD_TICKS}, and is then
 *       dropped by {@link #expire} as stale ({@link #STALE_AFTER_TICKS} after its latest sample),
 *       so nothing is drawn frozen in the sky indefinitely.
 *   <li><b>Known launch</b>: a fresh launch position is the first interpolation point until a
 *       second snapshot arrives. Its body starts at that known point, never at invented pre-launch travel.
 *   <li><b>One sample only</b> (a round that entered interest mid-flight): there is nothing to
 *       interpolate between, so the round is drawn from velocity extrapolation alone — starting one
 *       cadence behind the sample along its own velocity, exactly where a previous sample would
 *       have put it, so the second sample continues the motion without a stall or a hop — and holds
 *       at the same bound.
 *   <li><b>Correcting</b>: whenever a new sample lands somewhere other than where the round was
 *       being drawn at that moment (an early or late arrival, a guidance turn while extrapolating),
 *       the difference is carried as a correction that decays linearly to zero over
 *       {@link #CORRECTION_WINDOW_TICKS} — stretched, up to {@link #MAX_CORRECTION_TICKS}, when
 *       the round had been drawn further ahead than the new segment reaches, so that it holds
 *       still until the segment catches up rather than flying backwards. The drawn position is
 *       therefore continuous across every arrival and converges onto the authoritative segment
 *       within a bounded window. Two things are snaps, deliberately: a sample that lands after
 *       the round was already held silent (the previous sample can no longer describe one
 *       cadence of flight, so it is dropped and the round resumes from the new sample), and a
 *       disagreement wider than {@link #SNAP_CORRECTION_CADENCES} cadences of travel.
 *   <li><b>Pinned</b>: a committed causal moment ({@link #observeEvent}) pins the track exactly to
 *       where the server said the moment happened, and the clock no longer matters. An explosion
 *       happens where the server says it happened; the module that knows the moment was terminal
 *       then calls {@link #forget}.
 * </ul>
 *
 * <p><b>What this deliberately is not.</b> The client never simulates a projectile. There is no
 * collision, no fusing, no guidance, and no intercept decision here: every position that is not a
 * straight blend of two server samples is a bounded, visibly conservative continuation of the last
 * one, and a committed event's position wins over any of it. Nor does this type draw: it answers
 * "where should it be drawn, pointing which way, and as what", and Issue #153's {@code
 * ProjectileRenderer} — which may name Minecraft, as this module still may not — draws it.
 *
 * <p><b>What bounds the work.</b> Tracks are keyed by the projectile's visual id and capped at
 * {@link #MAX_TRACKS}; when the cap is reached the least recently <em>updated</em> track is
 * dropped — updated by a snapshot or an event, not by being drawn — so a client watching a large
 * engagement holds a bounded set rather than one entry per round ever seen. Each track holds
 * exactly two samples and one correction: no history buffer, no growth with flight duration.
 * Sampling is O(1) per track and writes into a caller-owned {@link ProjectilePose}; the
 * allocation-free per-frame path is {@link #forEachTrack} with {@link Track#sample} — one map
 * iterator per frame, nothing per track — because {@link #sample(long, long, double,
 * ProjectilePose)} looks its round up by a boxed key. Causal events are a fixed-length ring of
 * {@link #MAX_RECENT_EVENTS}.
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
     * The munition-kind ordinal a track carries when no launch event has named one.
     *
     * <p>Not every round a client draws was launched where it could see it: one that came into
     * interest mid-flight, or whose launch landed before this client joined, has only the snapshot
     * stream, and the snapshot stream deliberately carries no munition kind. Such a round is drawn
     * with {@code MunitionVisualStyle}'s default family rather than not drawn at all — the position
     * is authoritative either way, and only the body's size is a guess.
     */
    public static final int UNKNOWN_MUNITION_KIND = -1;

    /**
     * How many client ticks apart one round's snapshots are expected to land.
     *
     * <p>Mirrors {@code ProjectileSystem.SNAPSHOT_INTERVAL_TICKS}, which this module cannot see:
     * {@code voidcraft-client} depends on nothing in {@code voidcraft-domain}. {@code
     * ProjectileSnapshotCadenceWiringTest} in {@code voidcraft-bootstrap}, the one module allowed to
     * see both, pins the two to each other. It is the presentation delay — a
     * round is drawn this far behind its latest sample — and the length of every interpolated
     * segment, so a drift between the two would show as a torpedo drawn slightly too slow or too
     * fast, never as a hop.
     */
    public static final long EXPECTED_CADENCE_TICKS = 4;

    /**
     * How many ticks past the expected next arrival a round keeps moving on its last velocity
     * before it holds position.
     *
     * <p>Two missed cadences. Long enough that one late snapshot never shows as a stutter; short
     * enough — 400 ms — that a round whose sender has gone silent visibly stops rather than
     * drifting across the sky.
     */
    public static final long MAX_EXTRAPOLATION_TICKS = 2 * EXPECTED_CADENCE_TICKS;

    /**
     * The fewest ticks a disagreement between the drawn position and a newly arrived sample takes
     * to converge to zero.
     *
     * <p>One cadence: an ordinary correction is fully absorbed by the time the next snapshot is
     * due, so corrections never stack, and a guidance turn reads as a turn rather than a slide. A
     * correction that would otherwise make the round move backwards along its own segment (a
     * snapshot more than one cadence late, after the round was extrapolated past where the next
     * segment can take it) is stretched to as many ticks as it needs to hold still instead, up to
     * {@link #MAX_CORRECTION_TICKS}.
     */
    public static final long CORRECTION_WINDOW_TICKS = EXPECTED_CADENCE_TICKS;

    /**
     * The most ticks any correction may take. The extrapolation bound above caps how far ahead of
     * the next segment a round can have been drawn, so this is the longest hold that bound can
     * ever demand; anything that would need more is not a correction but a snap.
     */
    public static final long MAX_CORRECTION_TICKS = EXPECTED_CADENCE_TICKS + MAX_EXTRAPOLATION_TICKS;

    /**
     * How many cadences of travel a correction may span before the round snaps to the new sample
     * instead of converging.
     *
     * <p>Three: a late or turning arrival never disagrees by more than two cadences of travel (the
     * extrapolation bound), so every ordinary jitter converges. A disagreement larger than this —
     * a lag spike that delivers a whole burst of snapshots at once, or a sample that lands after
     * the round was already held silent — would converge only as a slide many times faster than
     * the round itself, which is a snap wearing a costume. The honest presentation is the snap.
     */
    public static final int SNAP_CORRECTION_CADENCES = 3;

    /**
     * How many ticks a held round stays drawable before it is dropped.
     *
     * <p>A round whose sender goes silent has usually left {@code
     * ProjectileBroadcast.INTEREST_RADIUS_METRES} mid-flight, and no terminal event will ever
     * arrive for it. It stops, holds for one second, and is then forgotten rather than drawn
     * frozen in the sky until {@link #MAX_TRACKS} pressure happens to evict it.
     */
    public static final long HOLD_TICKS = 20;

    /**
     * Ticks after a round's latest sample at which its track is stale and dropped: the cadence,
     * the extrapolation bound, and the hold.
     */
    public static final long STALE_AFTER_TICKS = EXPECTED_CADENCE_TICKS + MAX_EXTRAPOLATION_TICKS + HOLD_TICKS;

    /**
     * Insertion-ordered, and a snapshot re-inserts its track at the tail, so iteration from the head
     * is least-recently-updated first — the order {@link #MAX_TRACKS} eviction consumes. Not
     * access-ordered: a renderer drawing every track every frame must not be what decides which
     * silent round is dropped.
     */
    private final Map<Long, Track> tracks = new LinkedHashMap<>();

    private final Deque<CausalEvent> recentEvents = new ArrayDeque<>();

    /**
     * Munition identity learned from a launch whose round has no track yet.
     *
     * <p>A launch event is committed before the round's first periodic snapshot — the snapshot
     * cadence is phase-staggered, so the first one lands up to {@link #EXPECTED_CADENCE_TICKS}
     * ticks later — which means the moment that carries a round's family almost always arrives
     * before there is anything to hold it on. It is parked here and adopted by the track the first
     * snapshot creates.
     *
     * <p>Bounded exactly like {@link #tracks}: insertion-ordered and capped at {@link #MAX_TRACKS},
     * so a launch this client is told about and then never hears of again — a round that left
     * interest immediately — costs one entry until an older one is evicted, and never unbounded
     * growth. {@link #forget} drops one eagerly, and {@link #clear} drops all of them, which is what
     * makes a reconnect start from nothing.
     *
     * <p><b>A parked identity deliberately does not age out, and {@link #expire} does not touch
     * it.</b> That looks like an omission and is not: a parked entry exists precisely because no
     * track exists, so there is no arrival to measure staleness against, and the scenario it would
     * be aged out of is a round whose launch this client saw and whose snapshots it then stopped
     * receiving — a round that left interest and may re-enter it. A visual id is minted from a
     * counter that never repeats within a server's lifetime, so a snapshot arriving under that id
     * an arbitrary time later is the <em>same round</em>, and its family is still true. Forgetting
     * it would lose real information to save one map entry the cap already bounds. The two cases
     * where an id genuinely may be re-used — a reconnect, and the server re-minting ids while this
     * client was away — both run through {@link #clear}.
     */
    private final Map<Long, Integer> pendingMunitionKinds = new LinkedHashMap<>();

    /**
     * Bounded first-launch identities. Position anchors expire or are consumed by a first sample;
     * the first-arrival marker remains so a delayed duplicate cannot renew an obsolete birth point.
     */
    private final Map<Long, Launch> knownLaunches = new LinkedHashMap<>();

    /**
     * Records one periodic in-flight trajectory update, stamped with the client tick it arrived on.
     *
     * <p>Non-finite coordinates are dropped rather than stored. The decode this feeds is defensive
     * by design (see {@code ProjectileClientNetworking}), and a client that quietly draws nothing is
     * a far better failure than one that poisons its own state from a malformed payload.
     *
     * <p>A sample stamped earlier than the round's latest one is out of order and is ignored: the
     * latest authoritative word stays the latest. Two samples on the same tick are both applied,
     * in order; the second simply becomes the latest and the first the previous.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param worldX the world-space x
     * @param worldY the world-space y
     * @param worldZ the world-space z
     * @param velocityX the world-space velocity x, in metres per tick
     * @param velocityY the world-space velocity y, in metres per tick
     * @param velocityZ the world-space velocity z, in metres per tick
     * @param arrivalTick the client tick the sample arrived on
     * @return true when the update was stored
     */
    public boolean observeSnapshot(
            long projectileVisualId,
            double worldX,
            double worldY,
            double worldZ,
            float velocityX,
            float velocityY,
            float velocityZ,
            long arrivalTick) {
        if (!finite(worldX, worldY, worldZ) || !finite(velocityX, velocityY, velocityZ)) {
            return false;
        }
        Sample sample = new Sample(worldX, worldY, worldZ, velocityX, velocityY, velocityZ, arrivalTick);
        Track existing = tracks.get(projectileVisualId);
        Track updated;
        if (existing == null) {
            Launch launch = knownLaunches.get(projectileVisualId);
            Optional<Sample> birth = launch != null && launch.usableAt(arrivalTick)
                    ? Optional.of(new Sample(launch.worldX(), launch.worldY(), launch.worldZ(),
                            velocityX, velocityY, velocityZ, launch.arrivalTick()))
                    : Optional.empty();
            if (launch != null) {
                knownLaunches.put(projectileVisualId, launch.withoutAnchor());
            }
            updated = Track.fresh(projectileVisualId, adoptPendingMunitionKind(projectileVisualId), sample, birth);
        } else {
            if (arrivalTick < existing.latest().arrivalTick()) {
                return false;
            }
            updated = existing.continuedBy(sample);
            // Re-insert at the tail: this round was just updated, so it is the last to be evicted.
            tracks.remove(projectileVisualId);
        }
        tracks.put(projectileVisualId, updated);
        enforceTrackCap();
        return true;
    }

    /**
     * Records a known launch without creating a body before the first snapshot. A fresh launch
     * supplies the first interpolation point, so an accelerating round cannot be backprojected
     * behind its birth position. A late or repeated launch may teach identity but never rewinds an
     * existing track. The wire owner identifies LAUNCH and supplies its client arrival tick.
     *
     * @return true when the finite launch was stored
     */
    public boolean observeLaunch(long projectileVisualId, int eventKindOrdinal, int munitionKindOrdinal,
            double worldX, double worldY, double worldZ, long arrivalTick) {
        if (!recordEvent(projectileVisualId, eventKindOrdinal, worldX, worldY, worldZ)) {
            return false;
        }
        Track existing = tracks.get(projectileVisualId);
        knownLaunches.putIfAbsent(projectileVisualId,
                new Launch(worldX, worldY, worldZ, arrivalTick, existing == null));
        Iterator<Long> oldestFirst = knownLaunches.keySet().iterator();
        while (knownLaunches.size() > MAX_TRACKS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
        if (existing != null) {
            // Causal events, like snapshots, refresh the existing least-recently-updated policy.
            tracks.remove(projectileVisualId);
            tracks.put(projectileVisualId, existing.withMunitionKind(
                    learnedMunitionKind(existing.munitionKindOrdinal(), munitionKindOrdinal)));
            return true;
        }
        rememberPendingMunitionKind(projectileVisualId, munitionKindOrdinal);
        return true;
    }

    /**
     * Records one committed causal moment, and pins the named round's track to where the moment
     * happened.
     *
     * <p>Whether the moment <em>ends</em> a flight is deliberately not decided here: the event kind
     * arrives as a raw wire ordinal (the same way {@code ShieldImpactPacket} carries region and
     * severity ordinals), and the module that owns that wire enum is the one that knows which of
     * its members are terminal. That module calls {@link #forget} for those. Until it does, and for
     * a moment that is not terminal, the track samples at exactly the moment's position: a
     * committed position always wins over an interpolated one.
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
        return observeEvent(
                projectileVisualId, eventKindOrdinal, UNKNOWN_MUNITION_KIND, worldX, worldY, worldZ);
    }

    /**
     * Records one committed causal moment that also names the round's munition family.
     *
     * <p>Issue #153: a round's family never changes over its flight, so it rides the one-shot
     * launch and nothing else. The module that owns the wire enums decides which moment that is
     * and passes {@link #UNKNOWN_MUNITION_KIND} for every other — this store, which deliberately
     * does not know which ordinals mean what, simply learns a family the first time it is told one
     * and never unlearns it. A second naming for the same round, or one for a round whose family is
     * already known, changes nothing: identity is learned once.
     *
     * <p>A family named for a round that has no track yet is the ordinary case, not the exception
     * (see {@link #pendingMunitionKinds}), and is held until the first snapshot creates the track.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param eventKindOrdinal the committed wire event kind's ordinal, stored verbatim
     * @param munitionKindOrdinal the round's munition-kind ordinal, or {@link
     *     #UNKNOWN_MUNITION_KIND} for a moment that does not carry one
     * @param worldX the world-space x the moment happened at
     * @param worldY the world-space y the moment happened at
     * @param worldZ the world-space z the moment happened at
     * @return true when the moment was stored
     */
    public boolean observeEvent(
            long projectileVisualId,
            int eventKindOrdinal,
            int munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ) {
        if (!recordEvent(projectileVisualId, eventKindOrdinal, worldX, worldY, worldZ)) {
            return false;
        }
        Track existing = tracks.get(projectileVisualId);
        if (existing == null) {
            rememberPendingMunitionKind(projectileVisualId, munitionKindOrdinal);
            return true;
        }
        tracks.remove(projectileVisualId);
        tracks.put(projectileVisualId, existing.pinnedAt(
                worldX, worldY, worldZ,
                learnedMunitionKind(existing.munitionKindOrdinal(), munitionKindOrdinal)));
        return true;
    }

    private boolean recordEvent(long projectileVisualId, int eventKindOrdinal,
            double worldX, double worldY, double worldZ) {
        if (!finite(worldX, worldY, worldZ)) {
            return false;
        }
        recentEvents.addLast(new CausalEvent(projectileVisualId, eventKindOrdinal, worldX, worldY, worldZ));
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.removeFirst();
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
        pendingMunitionKinds.remove(projectileVisualId);
        knownLaunches.remove(projectileVisualId);
    }

    /**
     * Where one round should be drawn this frame.
     *
     * <p>O(1): the answer is written into {@code out}. The one allocation on this path is the boxed
     * map key; a renderer drawing every track every frame uses {@link #forEachTrack} and
     * {@link Track#sample} instead. When nothing is known about the round, or its track has gone
     * stale (see {@link #STALE_AFTER_TICKS}), {@code out} is left untouched and false is returned.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param clientTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @param out the pose to write into
     * @return true when the round is known and {@code out} now holds its pose
     * @throws IllegalArgumentException when the partial tick is outside {@code [0, 1]}
     */
    public boolean sample(long projectileVisualId, long clientTick, double partialTick, ProjectilePose out) {
        Track.requireValidPartialTick(partialTick);
        Track track = tracks.get(projectileVisualId);
        if (track == null || track.expired(clientTick)) {
            return false;
        }
        track.sample(clientTick, partialTick, out);
        return true;
    }

    /**
     * Drops every track whose sender has been silent for {@link #STALE_AFTER_TICKS}.
     *
     * <p>Called once per client tick by the module that owns the tick clock. O(live tracks), never
     * more than {@link #MAX_TRACKS}, once per tick rather than per frame. A stale track that has
     * not yet been pruned is refused by {@link #sample(long, long, double, ProjectilePose)} in the
     * meantime, and {@link Track#expired} is public so a caller on the {@link #forEachTrack} path
     * can refuse it too.
     *
     * <p>Tracks and pending birth anchors expire. A munition identity parked for a round that has
     * no track is left alone — see {@link #pendingMunitionKinds} for why, and what does drop one.
     *
     * @param clientTick the current client tick
     */
    public void expire(long clientTick) {
        tracks.values().removeIf(track -> track.expired(clientTick));
        knownLaunches.replaceAll((key, launch) -> clientTick - launch.arrivalTick() >= STALE_AFTER_TICKS
                ? launch.withoutAnchor() : launch);
    }

    /**
     * One round's two most recent samples and correction state.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @return the track, empty when nothing is known about that round
     */
    public Optional<Track> track(long projectileVisualId) {
        return Optional.ofNullable(tracks.get(projectileVisualId));
    }

    /**
     * Every round a position is currently known for, least recently updated first — the same order
     * {@link #MAX_TRACKS} eviction consumes.
     *
     * <p>Copies. A renderer visiting every track every frame should use {@link #forEachTrack}
     * instead.
     *
     * @return the live tracks, never null
     */
    public List<Track> tracks() {
        return List.copyOf(tracks.values());
    }

    /**
     * Visits every track in place, least recently updated first, without copying.
     *
     * <p>This is the renderer's seam: Issue #152 forbids allocation per frame per track in the
     * sampling path, and {@link #tracks()} copies a list per call, so a renderer that draws every
     * round every frame visits here and calls {@link Track#sample} on each — one map iterator per
     * frame, nothing per track. A track {@link #expire} has not yet pruned is still visited;
     * {@link Track#expired} says whether to draw it. The visitor must not observe a snapshot, an
     * event, or forget a track while visiting.
     *
     * @param visitor called once per track
     */
    public void forEachTrack(Consumer<? super Track> visitor) {
        for (Track track : tracks.values()) {
            visitor.accept(track);
        }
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
        pendingMunitionKinds.clear();
        knownLaunches.clear();
    }

    private void enforceTrackCap() {
        Iterator<Map.Entry<Long, Track>> oldestFirst = tracks.entrySet().iterator();
        while (tracks.size() > MAX_TRACKS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    /** Parks a munition family for a round the first snapshot has not created a track for yet. */
    private void rememberPendingMunitionKind(long projectileVisualId, int munitionKindOrdinal) {
        if (!isKnownMunitionKind(munitionKindOrdinal)
                || pendingMunitionKinds.containsKey(projectileVisualId)) {
            return;
        }
        pendingMunitionKinds.put(projectileVisualId, munitionKindOrdinal);
        Iterator<Map.Entry<Long, Integer>> oldestFirst = pendingMunitionKinds.entrySet().iterator();
        while (pendingMunitionKinds.size() > MAX_TRACKS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    /** The munition family parked for a round, consumed by the track that is about to hold it. */
    private int adoptPendingMunitionKind(long projectileVisualId) {
        Integer pending = pendingMunitionKinds.remove(projectileVisualId);
        return pending == null ? UNKNOWN_MUNITION_KIND : pending;
    }

    /**
     * The family a round is known by after being told one: the first answer wins, and a moment that
     * names none leaves what was already learned alone.
     */
    private static int learnedMunitionKind(int known, int arriving) {
        return isKnownMunitionKind(known) || !isKnownMunitionKind(arriving) ? known : arriving;
    }

    /**
     * Whether an ordinal names a family at all. Only the sign is checked: which ordinals are
     * <em>valid</em> is the wire module's knowledge, exactly as with an event kind's, and this
     * store holds whatever it was handed verbatim.
     */
    private static boolean isKnownMunitionKind(int munitionKindOrdinal) {
        return munitionKindOrdinal >= 0;
    }

    private static boolean finite(double a, double b, double c) {
        return Double.isFinite(a) && Double.isFinite(b) && Double.isFinite(c);
    }

    private record Launch(double worldX, double worldY, double worldZ, long arrivalTick, boolean hasAnchor) {
        private boolean usableAt(long tick) {
            return hasAnchor && tick >= arrivalTick && tick - arrivalTick < STALE_AFTER_TICKS;
        }

        private Launch withoutAnchor() {
            return hasAnchor ? new Launch(0, 0, 0, arrivalTick, false) : this;
        }
    }

    /**
     * One authoritative trajectory sample and the client tick it arrived on.
     *
     * @param worldX the world-space x
     * @param worldY the world-space y
     * @param worldZ the world-space z
     * @param velocityX the world-space velocity x, in metres per tick
     * @param velocityY the world-space velocity y, in metres per tick
     * @param velocityZ the world-space velocity z, in metres per tick
     * @param arrivalTick the client tick the sample arrived on
     */
    public record Sample(
            double worldX,
            double worldY,
            double worldZ,
            float velocityX,
            float velocityY,
            float velocityZ,
            long arrivalTick) {
    }

    /**
     * One round's two most recent authoritative samples, plus the correction being absorbed.
     *
     * <p>Immutable: an arrival replaces the whole track (once per snapshot, never per frame). The
     * convenience accessors {@link #worldX()} and friends read the latest sample, so a caller that
     * only wants the last authoritative word need not know there are two. The correction and
     * heading components are diagnostic: they exist so the policy can be inspected and tested, and
     * nothing outside this type should couple to them.
     *
     * @param projectileVisualId the projectile's server-minted visual id
     * @param munitionKindOrdinal which family of munition this round is, learned once from the
     *     launch that opened its flight, or {@link #UNKNOWN_MUNITION_KIND} when this client was
     *     never told; it is held for the life of the track so a renderer knows what it is drawing
     *     for the whole flight rather than only at the moment it was told
     * @param latest the most recent sample
     * @param previous the sample before it, or the fresh known launch point for the first segment
     * @param correctionX the x the drawn position was ahead of the new segment's start by, at arrival
     * @param correctionY the y the drawn position was ahead of the new segment's start by, at arrival
     * @param correctionZ the z the drawn position was ahead of the new segment's start by, at arrival
     * @param correctionTicks the ticks the correction takes to decay to zero
     * @param headingX the x of the last unit heading this round was known to have
     * @param headingY the y of the last unit heading this round was known to have
     * @param headingZ the z of the last unit heading this round was known to have
     * @param pinned whether a committed causal moment has fixed the round at {@code latest}
     */
    public record Track(
            long projectileVisualId,
            int munitionKindOrdinal,
            Sample latest,
            Optional<Sample> previous,
            double correctionX,
            double correctionY,
            double correctionZ,
            double correctionTicks,
            double headingX,
            double headingY,
            double headingZ,
            boolean pinned) {

        /**
         * A blended heading shorter than this fraction of the longer velocity is treated as having
         * cancelled: two near-opposite velocities blend through zero, and the chord between the
         * samples is the direction the round is actually being drawn as moving.
         */
        private static final double CANCELLED_HEADING_FRACTION = 0.25;

        /**
         * The latest sample's world-space x.
         *
         * @return the world-space x
         */
        public double worldX() {
            return latest.worldX();
        }

        /**
         * The latest sample's world-space y.
         *
         * @return the world-space y
         */
        public double worldY() {
            return latest.worldY();
        }

        /**
         * The latest sample's world-space z.
         *
         * @return the world-space z
         */
        public double worldZ() {
            return latest.worldZ();
        }

        /**
         * The latest sample's velocity x, in metres per tick.
         *
         * @return the velocity x
         */
        public float velocityX() {
            return latest.velocityX();
        }

        /**
         * The latest sample's velocity y, in metres per tick.
         *
         * @return the velocity y
         */
        public float velocityY() {
            return latest.velocityY();
        }

        /**
         * The latest sample's velocity z, in metres per tick.
         *
         * @return the velocity z
         */
        public float velocityZ() {
            return latest.velocityZ();
        }

        /**
         * Whether this round's sender has been silent for {@link #STALE_AFTER_TICKS}: it has
         * stopped, held, and should no longer be drawn.
         *
         * @param clientTick the current client tick
         * @return true when the track is stale
         */
        public boolean expired(long clientTick) {
            return clientTick - latest.arrivalTick() >= STALE_AFTER_TICKS;
        }

        /**
         * Where this round should be drawn at the given moment. O(1); allocates nothing.
         *
         * <p>Always writes both a position and a unit heading: a round with no velocity of its own
         * is drawn pointing the way it last pointed, never the way whatever round was sampled into
         * {@code out} before it happened to point.
         *
         * @param clientTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @param out the pose to write into
         * @throws IllegalArgumentException when the partial tick is outside {@code [0, 1]}
         */
        public void sample(long clientTick, double partialTick, ProjectilePose out) {
            requireValidPartialTick(partialTick);
            if (pinned) {
                out.setPosition(latest.worldX(), latest.worldY(), latest.worldZ());
                if (!out.setHeading(latest.velocityX(), latest.velocityY(), latest.velocityZ())) {
                    out.setHeading(headingX, headingY, headingZ);
                }
                return;
            }
            double age = Math.max(0.0, (clientTick - latest.arrivalTick()) + partialTick);
            double x;
            double y;
            double z;
            if (previous.isPresent() && age < EXPECTED_CADENCE_TICKS) {
                Sample from = previous.orElseThrow();
                double fraction = age / EXPECTED_CADENCE_TICKS;
                x = from.worldX() + (latest.worldX() - from.worldX()) * fraction;
                y = from.worldY() + (latest.worldY() - from.worldY()) * fraction;
                z = from.worldZ() + (latest.worldZ() - from.worldZ()) * fraction;
                blendedHeading(from, fraction, out);
            } else {
                // Past the expected next arrival with two samples, or a lone sample drawn one cadence
                // behind: either way, continue from the latest sample along its own velocity, for a
                // bounded number of ticks past the expected next arrival, then hold.
                double elapsed = Math.min(age, EXPECTED_CADENCE_TICKS + MAX_EXTRAPOLATION_TICKS)
                        - EXPECTED_CADENCE_TICKS;
                x = latest.worldX() + latest.velocityX() * elapsed;
                y = latest.worldY() + latest.velocityY() * elapsed;
                z = latest.worldZ() + latest.velocityZ() * elapsed;
                if (!out.setHeading(latest.velocityX(), latest.velocityY(), latest.velocityZ())) {
                    out.setHeading(headingX, headingY, headingZ);
                }
            }
            if (age < correctionTicks) {
                double remaining = 1.0 - age / correctionTicks;
                x += correctionX * remaining;
                y += correctionY * remaining;
                z += correctionZ * remaining;
            }
            out.setPosition(x, y, z);
        }

        /**
         * The heading part way from the previous velocity to the latest. A blend of two
         * near-opposite velocities passes through zero, where its direction means nothing; there
         * the chord between the samples is used, and if the samples share a position, the last
         * heading this round was known to have.
         */
        private void blendedHeading(Sample from, double fraction, ProjectilePose out) {
            double bx = from.velocityX() + (latest.velocityX() - from.velocityX()) * fraction;
            double by = from.velocityY() + (latest.velocityY() - from.velocityY()) * fraction;
            double bz = from.velocityZ() + (latest.velocityZ() - from.velocityZ()) * fraction;
            double longest = Math.max(squaredLength(from.velocityX(), from.velocityY(), from.velocityZ()),
                    squaredLength(latest.velocityX(), latest.velocityY(), latest.velocityZ()));
            double cancelled = CANCELLED_HEADING_FRACTION * CANCELLED_HEADING_FRACTION * longest;
            if (squaredLength(bx, by, bz) >= cancelled && out.setHeading(bx, by, bz)) {
                return;
            }
            if (out.setHeading(
                    latest.worldX() - from.worldX(),
                    latest.worldY() - from.worldY(),
                    latest.worldZ() - from.worldZ())) {
                return;
            }
            out.setHeading(headingX, headingY, headingZ);
        }

        /** A track for a round nothing was known about until this sample. */
        private static Track fresh(long projectileVisualId, int munitionKindOrdinal, Sample sample) {
            return fresh(projectileVisualId, munitionKindOrdinal, sample, Optional.empty());
        }

        private static Track fresh(long projectileVisualId, int munitionKindOrdinal, Sample sample,
                Optional<Sample> birth) {
            return new Track(projectileVisualId, munitionKindOrdinal, sample, birth,
                    0.0, 0.0, 0.0, CORRECTION_WINDOW_TICKS, 0.0, 0.0, 1.0, false)
                    .withHeadingFrom(sample);
        }

        private Track withMunitionKind(int learned) {
            return learned == munitionKindOrdinal ? this
                    : new Track(projectileVisualId, learned, latest, previous,
                            correctionX, correctionY, correctionZ, correctionTicks,
                            headingX, headingY, headingZ, pinned);
        }

        /**
         * This track continued by a newer sample: the latest becomes the previous, and whatever
         * the round was being drawn at when the sample arrived becomes the correction to absorb.
         *
         * <p>Three cases are not a plain continuation. A track already stale is replaced outright,
         * as if the round were new. A track that had reached its hold — the new sample is more
         * than a cadence plus the extrapolation bound after the last — drops its previous sample,
         * because that sample can no longer describe one cadence of flight; the round is drawn
         * from the new sample's velocity as a mid-flight entry is. And a correction wider than
         * {@link #SNAP_CORRECTION_CADENCES} cadences of travel is discarded, so the round snaps.
         *
         * <p>The correction window is stretched past {@link #CORRECTION_WINDOW_TICKS} when the
         * drawn position was further along the new segment than the segment itself reaches: the
         * window is set so the round's net motion along the segment is never negative, so it holds
         * still until the truth catches up instead of flying backwards. {@link
         * #MAX_CORRECTION_TICKS} caps that stretch.
         */
        private Track continuedBy(Sample sample) {
            if (expired(sample.arrivalTick())) {
                // The round's family is not re-learned by a later snapshot, so a gap in the stream
                // must not silently turn a torpedo back into an unknown round.
                return fresh(projectileVisualId, munitionKindOrdinal, sample);
            }
            ProjectilePose drawnAtArrival = new ProjectilePose();
            sample(sample.arrivalTick(), 0.0, drawnAtArrival);
            boolean held = sample.arrivalTick() - latest.arrivalTick()
                    > EXPECTED_CADENCE_TICKS + MAX_EXTRAPOLATION_TICKS;
            Optional<Sample> from = held ? Optional.empty() : Optional.of(latest);
            // The new segment's start and its displacement: from the previous sample to the new
            // one, or, with no usable previous, one cadence of the new sample's own velocity.
            double startX;
            double startY;
            double startZ;
            double segmentX;
            double segmentY;
            double segmentZ;
            if (from.isPresent()) {
                startX = latest.worldX();
                startY = latest.worldY();
                startZ = latest.worldZ();
                segmentX = sample.worldX() - startX;
                segmentY = sample.worldY() - startY;
                segmentZ = sample.worldZ() - startZ;
            } else {
                segmentX = sample.velocityX() * EXPECTED_CADENCE_TICKS;
                segmentY = sample.velocityY() * EXPECTED_CADENCE_TICKS;
                segmentZ = sample.velocityZ() * EXPECTED_CADENCE_TICKS;
                startX = sample.worldX() - segmentX;
                startY = sample.worldY() - segmentY;
                startZ = sample.worldZ() - segmentZ;
            }
            double correctionX = drawnAtArrival.worldX() - startX;
            double correctionY = drawnAtArrival.worldY() - startY;
            double correctionZ = drawnAtArrival.worldZ() - startZ;
            double segmentSquared = squaredLength(segmentX, segmentY, segmentZ);
            double cadenceOfVelocity = Math.sqrt(squaredLength(
                    sample.velocityX(), sample.velocityY(), sample.velocityZ())) * EXPECTED_CADENCE_TICKS;
            double travel = Math.max(Math.sqrt(segmentSquared), cadenceOfVelocity);
            double correctionLength = Math.sqrt(squaredLength(correctionX, correctionY, correctionZ));
            double correctionTicks = CORRECTION_WINDOW_TICKS;
            if (correctionLength > SNAP_CORRECTION_CADENCES * travel) {
                correctionX = 0.0;
                correctionY = 0.0;
                correctionZ = 0.0;
            } else if (segmentSquared > 0.0) {
                // How far along the segment the drawn position already was, as a fraction of the
                // segment. Above one, the round would have to move backwards to reach the segment
                // end on time; a window this many cadences long makes its net motion exactly zero.
                double alongSegment = (correctionX * segmentX + correctionY * segmentY + correctionZ * segmentZ)
                        / segmentSquared;
                correctionTicks = Math.min(MAX_CORRECTION_TICKS,
                        Math.max(CORRECTION_WINDOW_TICKS, alongSegment * EXPECTED_CADENCE_TICKS));
            }
            return new Track(projectileVisualId, munitionKindOrdinal, sample, from,
                    correctionX, correctionY, correctionZ, correctionTicks,
                    headingX, headingY, headingZ, false)
                    .withHeadingFrom(sample);
        }

        /**
         * This track fixed at a committed moment's position, its last velocity kept for the
         * heading and the moment's munition family folded in — which is how a launch that lands
         * after the round's first snapshot still names it.
         */
        private Track pinnedAt(double worldX, double worldY, double worldZ, int learnedMunitionKind) {
            Sample moment = new Sample(
                    worldX, worldY, worldZ,
                    latest.velocityX(), latest.velocityY(), latest.velocityZ(),
                    latest.arrivalTick());
            return new Track(projectileVisualId, learnedMunitionKind, moment, Optional.empty(),
                    0.0, 0.0, 0.0, CORRECTION_WINDOW_TICKS, headingX, headingY, headingZ, true);
        }

        /** This track remembering the sample's velocity direction as its last known heading, if any. */
        private Track withHeadingFrom(Sample sample) {
            double length = Math.sqrt(squaredLength(sample.velocityX(), sample.velocityY(), sample.velocityZ()));
            if (!(length > 0.0)) {
                return this;
            }
            return new Track(projectileVisualId, munitionKindOrdinal, latest, previous,
                    correctionX, correctionY, correctionZ, correctionTicks,
                    sample.velocityX() / length, sample.velocityY() / length, sample.velocityZ() / length,
                    pinned);
        }

        static void requireValidPartialTick(double partialTick) {
            if (!Double.isFinite(partialTick) || partialTick < 0.0 || partialTick > 1.0) {
                throw new IllegalArgumentException("partial tick must be in [0, 1], got " + partialTick);
            }
        }

        private static double squaredLength(double x, double y, double z) {
            return x * x + y * y + z * z;
        }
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
