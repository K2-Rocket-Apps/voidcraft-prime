package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.pointdefense.InterceptFlashEffects;
import dev.voidcraft.client.projectile.ImpactEffects;
import dev.voidcraft.client.projectile.LaunchFlashEffects;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.projectile.ProjectileTracks;
import dev.voidcraft.client.projectile.TorpedoTrailEffects;
import dev.voidcraft.model.projectile.ImpactPresentationKind;
import dev.voidcraft.model.projectile.MunitionKind;

/**
 * The client's one live {@link ProjectileTracks} store, its own tick clock, and the only place a
 * wire event-kind ordinal becomes a decision about that store.
 *
 * <p>Mirrors {@code ShieldImpactClientState}'s shape exactly: a single static store the receiver
 * hands decoded payloads to, a private tick counter, and a reset for the connection lifetime. The
 * clock is a private counter rather than {@code Level#getGameTime} for the same reason the shield
 * and weapon equivalents keep one: interpolation and its bounded extrapolation are presentation
 * concerns, and a world whose game time is frozen — {@code /tick freeze}, a paused singleplayer
 * world — must still age a round's correction out and still stop a silent round. Every snapshot is
 * stamped with this clock on arrival, and a renderer samples against it.
 *
 * <p>Client-thread confined. The network receiver hands its work over with {@code
 * Minecraft#execute} rather than touching the store from the netty thread.
 */
public final class ProjectileClientState {

    private static final ProjectileTracks TRACKS = new ProjectileTracks();

    private static final InterceptFlashEffects FLASHES = new InterceptFlashEffects();

    private static final TorpedoTrailEffects TORPEDO_TRAILS = new TorpedoTrailEffects();

    private static final LaunchFlashEffects LAUNCH_FLASHES = new LaunchFlashEffects();

    private static final ImpactEffects IMPACT_EFFECTS = new ImpactEffects();

    private static long clientTick;

    /** The server's developer simulation timescale in thousandths (ADR-0059); 1000 is 1.0. */
    private static int timescaleThousandths = 1000;

    /** Thousandths of a clock tick accumulated toward the next one while slowed. */
    private static int carried;

    private ProjectileClientState() {
    }

    /**
     * The live track store.
     *
     * @return the store
     */
    public static ProjectileTracks tracks() {
        return TRACKS;
    }

    /**
     * The live kill-flash store.
     *
     * @return the store
     */
    public static InterceptFlashEffects flashes() {
        return FLASHES;
    }

    /**
     * The live exhaust-trail point store.
     *
     * @return the store
     */
    public static TorpedoTrailEffects torpedoTrails() {
        return TORPEDO_TRAILS;
    }

    /**
     * The live launch-flash store.
     *
     * @return the store
     */
    public static LaunchFlashEffects launchFlashes() {
        return LAUNCH_FLASHES;
    }

    /**
     * The live impact-effect sequence store: Issue #155's flash, spark/debris, explosion, and
     * residue for a hull hit or a fizzled miss.
     *
     * @return the store
     */
    public static ImpactEffects impactEffects() {
        return IMPACT_EFFECTS;
    }

    /**
     * The current clock tick: the clock snapshots are stamped with and tracks are sampled against.
     *
     * <p>At the default timescale this is one per client tick. While the server's developer
     * timescale (ADR-0059) has slowed the simulation, it advances at the same fraction, so the
     * snapshot cadence, extrapolation bound, correction window and staleness — all counted in these
     * ticks, and all mirroring server-side Voidcraft ticks — keep meaning what they mean at 1.0.
     *
     * @return a monotonically increasing count of clock ticks since launch
     */
    public static long tick() {
        return clientTick;
    }

    /**
     * Advances the clock by one client tick's worth of simulation time and, when that completes a
     * clock tick, drops every track whose sender has been silent for {@link
     * ProjectileTracks#STALE_AFTER_TICKS}. Called once per client tick.
     *
     * @return true when the clock ticked
     */
    public static boolean advanceTick() {
        carried += timescaleThousandths;
        if (carried < 1000) {
            return false;
        }
        carried -= 1000;
        clientTick++;
        TRACKS.expire(clientTick);
        return true;
    }

    /**
     * How far through the current clock tick a frame is, given how far through the current client
     * tick it is.
     *
     * @param framePartialTick the frame's partial client tick, in {@code [0, 1]}
     * @return the partial clock tick, in {@code [0, 1]}; the frame's own value at 1.0
     */
    public static double partialTick(double framePartialTick) {
        if (timescaleThousandths == 1000) {
            return framePartialTick;
        }
        return Math.min(1.0, (carried + framePartialTick * timescaleThousandths) / 1000.0);
    }

    /**
     * Applies the server's developer simulation timescale. Out-of-range values are ignored.
     *
     * @param thousandths the scale in thousandths, {@code 100..1000}
     */
    public static void timescale(int thousandths) {
        if (thousandths < 100 || thousandths > 1000) {
            return;
        }
        timescaleThousandths = thousandths;
    }

    /**
     * The server's developer simulation timescale as this client last heard it (ADR-0059), for the
     * other presentation clocks that count server-side Voidcraft ticks — the tractor beam's.
     *
     * @return thousandths, {@code 100..1000}; 1000 is 1.0
     */
    public static int timescaleThousandths() {
        return timescaleThousandths;
    }

    /** Returns the clock to 1.0 when the connection that set it ends. */
    public static void resetTimescale() {
        timescaleThousandths = 1000;
        carried = 0;
    }

    /**
     * Lays down one exhaust trail point for every live round whose own emission cadence allows it
     * at this tick, from the round's interpolated position.
     *
     * <p>Issue #154's emission is per tick, not per frame: {@code VoidcraftClientBootstrap} calls
     * this once per client tick, separately from {@link #advanceTick()}, because it alone needs the
     * viewer's position to resolve each round's distance-based level of detail. The position sampled
     * is {@link ProjectileTracks.Track#sample}'s interpolated pose at this tick boundary (partial
     * tick zero), not the raw latest snapshot: a trail drawn from the same authoritative-but-bounded
     * curve the round itself is drawn along cannot show a kink between the two.
     *
     * @param viewerWorldX the viewer's current world-space x
     * @param viewerWorldY the viewer's current world-space y
     * @param viewerWorldZ the viewer's current world-space z
     */
    public static void emitTrailPoints(double viewerWorldX, double viewerWorldY, double viewerWorldZ) {
        ProjectilePose pose = new ProjectilePose();
        int flak = MunitionKind.FLAK.ordinal();
        TRACKS.forEachTrack(track -> {
            // Issue #716: a flak shell's streak is its own tracer (FlakFxRenderer), not an exhaust trail.
            if (track.expired(clientTick) || track.munitionKindOrdinal() == flak) {
                return;
            }
            track.sample(clientTick, 0.0, pose);
            double dx = pose.worldX() - viewerWorldX;
            double dy = pose.worldY() - viewerWorldY;
            double dz = pose.worldZ() - viewerWorldZ;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            // The real broadcast radius, not TorpedoTrailStyle's own restatement of it: this module
            // is the one allowed to see both, exactly as ProjectileRenderer passes it to
            // ProjectileBodyDetail.select rather than trusting MunitionVisualStyle's copy.
            TORPEDO_TRAILS.observeTick(
                    track.projectileVisualId(), track.munitionKindOrdinal(),
                    pose.worldX(), pose.worldY(), pose.worldZ(), distance,
                    ProjectileBroadcast.INTEREST_RADIUS_METRES, clientTick);
        });
    }

    /**
     * Applies one decoded trajectory snapshot, stamped with the current client tick.
     *
     * @param payload the snapshot
     */
    public static void acceptSnapshot(ProjectileSnapshotPacket.Payload payload) {
        if (payload == null) {
            return;
        }
        TRACKS.observeSnapshot(
                payload.projectileVisualId(),
                payload.worldX(),
                payload.worldY(),
                payload.worldZ(),
                payload.velocityX(),
                payload.velocityY(),
                payload.velocityZ(),
                clientTick);
    }

    /**
     * Applies one decoded causal event, dropping the round's track when the event ended its flight.
     *
     * <p>Issue #152's terminal-event contract: the remembered causal moment carries the exact
     * authoritative position an explosion is drawn at, and there is no longer a track to draw a
     * ghost from, so nothing interpolated survives a terminal event. The store is asked to record
     * the moment before the round is forgotten so that a payload the store refuses (a non-finite
     * coordinate) forgets nothing: a malformed packet leaves the live track alone rather than
     * silently deleting a round the server is still flying.
     *
     * <p>The decode is deliberately defensive, for the same reason {@code
     * ShieldImpactClientNetworking}'s is: the kind arrives as an ordinal, so a payload from a newer
     * server naming a member this client does not have is dropped rather than throwing out of the
     * network thread. A client that shows nothing is a far better failure than one that
     * disconnects. Issue #153's munition kind arrives the same way and is decoded the same way,
     * with one difference: an unreadable <em>munition</em> ordinal drops the round's identity, not
     * the moment. The position is still authoritative, so the round is still drawn — with the
     * default family — and only its size is a guess.
     *
     * <p>The result is what gates the moment's sound: {@code ProjectileClientNetworking} plays a cue
     * only for a moment this store actually accepted, so a payload that is dropped — an unknown kind,
     * a non-finite position — is dropped for the ear as well as the eye, and audio never announces
     * something the presentation refused to show.
     *
     * @param payload the event
     * @return true when the moment was recognised and stored, false when it was dropped
     */
    public static boolean acceptEvent(ProjectileEventPacket.Payload payload) {
        if (payload == null) {
            return false;
        }
        ProjectileEventKind[] kinds = ProjectileEventKind.values();
        int ordinal = payload.eventKindOrdinal();
        if (ordinal < 0 || ordinal >= kinds.length) {
            return false;
        }
        int munitionKindOrdinal = munitionKindOrdinal(kinds[ordinal], payload);
        boolean stored = kinds[ordinal] == ProjectileEventKind.LAUNCH
                ? TRACKS.observeLaunch(payload.projectileVisualId(), ordinal, munitionKindOrdinal,
                        payload.worldX(), payload.worldY(), payload.worldZ(), clientTick)
                : TRACKS.observeEvent(payload.projectileVisualId(), ordinal, munitionKindOrdinal,
                        payload.worldX(), payload.worldY(), payload.worldZ());
        if (stored && kinds[ordinal] == ProjectileEventKind.INTERCEPT) {
            // Issue #156's kill flash: an interception, and no other moment, makes one. That is what
            // stops a hull-impact explosion and a kill flash both firing for one round — the server
            // commits one terminal moment per round and this is the one place a client decides what
            // a moment means — and the flash store refuses a repeat for a round it has already shown.
            // An INTERCEPT never reaches IMPACT_EFFECTS below: Issue #155's layered sequence is for
            // a hull hit or a fizzled miss only, and an interception must never look like either.
            FLASHES.accept(
                    payload.projectileVisualId(), payload.worldX(), payload.worldY(), payload.worldZ(),
                    clientTick);
        }
        // Issue #716: a flak shell's launch and burst are drawn by its own muzzle flash and layered burst, so
        // the generic launch flash and impact sequence would only double them.
        boolean flak = (kinds[ordinal] == ProjectileEventKind.LAUNCH ? munitionKindOrdinal
                : trackedMunitionKindOrdinal(payload.projectileVisualId()))
                == MunitionKind.FLAK.ordinal();
        if (stored && flak && kinds[ordinal] == ProjectileEventKind.LAUNCH) {
            FlakFxState.muzzle(payload.projectileVisualId(), payload.worldX(), payload.worldY(), payload.worldZ());
        }
        if (stored && !flak && kinds[ordinal] == ProjectileEventKind.LAUNCH) {
            // Issue #154's launch flash: the tube's exit point, and the family the round leaves as,
            // both arrive on this one moment.
            LAUNCH_FLASHES.accept(
                    payload.projectileVisualId(), munitionKindOrdinal, payload.worldX(),
                    payload.worldY(), payload.worldZ(), clientTick);
        }
        if (stored && !flak && kinds[ordinal] == ProjectileEventKind.IMPACT) {
            // Issue #155's layered sequence: flash, spark/debris, explosion, residue, at the
            // authoritative hull-hit position. The munition kind the track already knows for this
            // round — learned from its launch and carried through the pin above — is what a warhead
            // scale is read from; the moment itself carries none.
            IMPACT_EFFECTS.accept(
                    payload.projectileVisualId(), ImpactPresentationKind.IMPACT,
                    trackedMunitionKindOrdinal(payload.projectileVisualId()),
                    payload.worldX(), payload.worldY(), payload.worldZ(), clientTick);
        }
        if (stored && !flak && kinds[ordinal] == ProjectileEventKind.MISS) {
            // Issue #155's brief, dim fizzle: no flight ending in space is drawn as though it had
            // struck a hull.
            IMPACT_EFFECTS.accept(
                    payload.projectileVisualId(), ImpactPresentationKind.MISS,
                    trackedMunitionKindOrdinal(payload.projectileVisualId()),
                    payload.worldX(), payload.worldY(), payload.worldZ(), clientTick);
        }
        if (stored && endsFlight(kinds[ordinal])) {
            TRACKS.forget(payload.projectileVisualId());
            // The trail stops growing the instant a moment ends the flight; the points already laid
            // down stay and fade on their own lifetime, so an intercepted round leaves a dissipating
            // trail rather than losing it the same tick it was destroyed.
            TORPEDO_TRAILS.stopEmitting(payload.projectileVisualId());
        }
        return stored;
    }

    /**
     * The munition family a causal moment names, or {@link ProjectileTracks#UNKNOWN_MUNITION_KIND}.
     *
     * <p>Only a launch carries one — every other kind is sent with {@code
     * ProjectileEventPacket.UNKNOWN_MUNITION_KIND} — so a munition ordinal riding any other moment
     * is ignored rather than trusted, and an ordinal naming a family this client does not have is
     * dropped rather than thrown.
     */
    private static int munitionKindOrdinal(
            ProjectileEventKind kind, ProjectileEventPacket.Payload payload) {
        if (kind != ProjectileEventKind.LAUNCH) {
            return ProjectileTracks.UNKNOWN_MUNITION_KIND;
        }
        int ordinal = payload.munitionKindOrdinal();
        if (ordinal < 0 || ordinal >= MunitionKind.values().length) {
            return ProjectileTracks.UNKNOWN_MUNITION_KIND;
        }
        return ordinal;
    }

    /**
     * The munition family a round's track already knows, for an {@code IMPACT} or {@code MISS}
     * moment — neither of which carries one on the wire itself (see {@link #munitionKindOrdinal}).
     *
     * <p>Called after {@code TRACKS.observeEvent} above has pinned the track to this moment's
     * position but before {@code TRACKS.forget} removes it, so the family learned from the round's
     * launch — or {@link ProjectileTracks#UNKNOWN_MUNITION_KIND} for a round whose launch this
     * client never saw — is still there to read.
     */
    private static int trackedMunitionKindOrdinal(long projectileVisualId) {
        return TRACKS.track(projectileVisualId)
                .map(ProjectileTracks.Track::munitionKindOrdinal)
                .orElse(ProjectileTracks.UNKNOWN_MUNITION_KIND);
    }

    /**
     * Drops every track, every remembered event, every kill flash, every trail point, every launch
     * flash, and every impact-effect sequence.
     *
     * <p>Called on disconnect and on joining a world, exactly as {@code
     * ShieldImpactClientState.reset} is: a reconnecting client must not keep a trajectory anchored
     * to a projectile id the server may have re-minted while it was away. The clock is left alone,
     * as the shield and weapon clocks are: it is monotonic for the client's lifetime, and the
     * store it stamps is now empty.
     */
    public static void reset() {
        TRACKS.clear();
        FLASHES.clear();
        TORPEDO_TRAILS.clear();
        LAUNCH_FLASHES.clear();
        IMPACT_EFFECTS.clear();
    }

    /**
     * Whether a committed causal moment is the last one a client will ever hear about that round.
     *
     * <p>{@link ProjectileEventKind#LAUNCH} is the one member that is not: it opens a flight the
     * snapshot stream then follows. The other three each end one.
     */
    private static boolean endsFlight(ProjectileEventKind kind) {
        return kind != ProjectileEventKind.LAUNCH;
    }
}
