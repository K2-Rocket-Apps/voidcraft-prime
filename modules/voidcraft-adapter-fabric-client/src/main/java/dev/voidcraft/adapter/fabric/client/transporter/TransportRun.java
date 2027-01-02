package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.client.transporter.TransportEndTrack;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.joml.Vector3d;

/**
 * One transport as this client follows it (#1114): what the server's events said, the clock that runs between them,
 * and the {@link TransportScene} it makes each frame. It decides nothing the server owns: it never begins, commits or
 * ends a transport. Its clock starts at the server's sequence tick and runs with the client's ticks, is set again when
 * the server's tick is more than {@value #RESYNC_TICKS} away, and holds at the commit until the server reports it, so
 * a lagging server never has the passenger shown arriving, or back at the source, before it moved them.
 *
 * <p>Pure apart from the {@link StandMaker} it is given, so the scenes of a commit, an abort and a late join are
 * tested without a game. Client thread only.
 */
final class TransportRun {

    /** A sequence tick this far from the local clock sets it again. */
    static final int RESYNC_TICKS = 3;

    /** Ticks without an event after which an end is quiet: one whose ship this client does not hold is left out. */
    static final int QUIET_TICKS = 10;

    /** The most transports drawn at once, nearest first (plan section 14.3). */
    static final int MAX_SCENES = 16;

    /** The most stands drawn at once, nearest first. */
    static final int MAX_STANDS = 24;

    /** Places one end of a beam this frame. */
    @FunctionalInterface
    interface StandMaker {
        /**
         * @param passenger the passenger
         * @param arriving whether it is where they arrive
         * @param end what the server last said of the end
         * @param at where it is drawn when no ship carries it, moved smoothly between updates
         * @param fresh whether the server has spoken of the transport within {@value #QUIET_TICKS} ticks
         * @param seed the passenger's seed
         * @return the stand, or empty to leave it out this frame
         */
        Optional<TransportScene.Stand> stand(UUID passenger, boolean arriving, TransportCycleEvent.End end,
                WorldPoint at, boolean fresh, float seed);
    }

    private record EndKey(UUID passenger, boolean arriving) {
    }

    private long start;
    private List<TransportCycleEvent.Leg> legs = List.of();
    private TransportCycleEvent.Look look = TransportCycleEvent.Look.STANDARD;
    private int commitTick = TransportCycleEvent.STANDARD_COMMIT;
    private boolean committed;
    private boolean ended;
    private long endedAt;
    private double cut = TransportEffectTimeline.NOT_CUT;
    private long heardAt;
    private int lastCueTick = -1;
    private volatile boolean gone;
    private final Map<UUID, AtomicInteger> budgets = new HashMap<>();
    private final Map<EndKey, TransportEndTrack> tracks = new HashMap<>();
    /** Each end where it stood at the start of this client tick: what a particle riding it is placed by. */
    private Map<EndKey, TransportScene.Stand> placed = Map.of();

    /**
     * @param first the first event this client heard of it
     * @param clientTick the client tick it was heard on
     */
    TransportRun(TransportCycleEvent first, long clientTick) {
        this.start = clientTick - first.sequenceTick();
        accept(first, clientTick);
        if (first.kind() != TransportCycleEvent.Kind.START) {
            // Heard of late: what was due before now is over, so only what is still to come is played.
            lastCueTick = standard(clientTick);
        }
    }

    /**
     * Takes one of the server's events.
     *
     * @param event the event
     * @param clientTick the client tick it was heard on
     */
    void accept(TransportCycleEvent event, long clientTick) {
        Objects.requireNonNull(event, "event");
        // The move is taken from the event before the clock is held, so an event past the commit is not pulled back.
        if (event.committed() || event.kind() == TransportCycleEvent.Kind.COMMIT
                || event.kind() == TransportCycleEvent.Kind.COMPLETE) {
            committed = true;
        }
        hold(clientTick);
        if (Math.abs(tick(clientTick) - event.sequenceTick()) > RESYNC_TICKS) {
            start = clientTick - event.sequenceTick();
        }
        heardAt = clientTick;
        if (!event.legs().isEmpty()) {
            legs = event.legs();
            for (TransportCycleEvent.Leg leg : legs) {
                leg.from().ifPresent(end -> heard(new EndKey(leg.passenger(), false), end.at(), clientTick));
                leg.to().ifPresent(end -> heard(new EndKey(leg.passenger(), true), end.at(), clientTick));
            }
        }
        look = event.look();
        commitTick = event.commitTick();
        switch (event.kind()) {
            case COMPLETE -> end(clientTick);
            case ABORT -> {
                if (!ended && !committed) {
                    cut = standard(clientTick);
                }
                end(clientTick);
            }
            default -> {
            }
        }
    }

    private void heard(EndKey key, WorldPoint at, long clientTick) {
        TransportEndTrack track = tracks.get(key);
        if (track == null) {
            tracks.put(key, new TransportEndTrack(at, clientTick));
        } else {
            track.heard(at, clientTick);
        }
    }

    private void end(long clientTick) {
        if (!ended) {
            ended = true;
            endedAt = clientTick;
        }
    }

    /**
     * Holds the clock at the commit while the server has not reported it; once a client tick.
     *
     * @param clientTick the client tick
     */
    void hold(long clientTick) {
        if (!committed && !ended && clientTick - start > commitTick) {
            start = clientTick - commitTick;
        }
    }

    /**
     * @param clientTick the client tick
     * @return the server's sequence tick as this client keeps it, whole
     */
    int tick(long clientTick) {
        long tick = Math.max(0, clientTick - start);
        if (!committed && !ended) {
            tick = Math.min(tick, commitTick);
        }
        return (int) Math.min(Integer.MAX_VALUE, tick);
    }

    /**
     * @param clientTick the client tick
     * @param partialTick the frame's fraction of it
     * @return the server's sequence tick with its fraction, never past an unreported commit
     */
    double raw(long clientTick, float partialTick) {
        double raw = tick(clientTick) + (double) partialTick;
        return !committed && !ended ? Math.min(raw, commitTick) : raw;
    }

    /**
     * @param clientTick the client tick
     * @return where it is on the standard table, whole: an involuntary transport's stretched
     */
    int standard(long clientTick) {
        return TransportEffectTimeline.standardTick(tick(clientTick), commitTick);
    }

    /**
     * @param clientTick the client tick
     * @param partialTick the frame's fraction
     * @return where it is on the standard table, with its fraction; at the cut once aborted
     */
    double standard(long clientTick, float partialTick) {
        return aborted() ? cut : TransportEffectTimeline.standardTick(raw(clientTick, partialTick), commitTick);
    }

    /**
     * @param clientTick the client tick
     * @param partialTick the frame's fraction
     * @return ticks since it ended, with their fraction; under 0 while it runs
     */
    double since(long clientTick, float partialTick) {
        return ended ? clientTick - endedAt + (double) partialTick : TransportEffectTimeline.NOT_CUT;
    }

    /**
     * @param clientTick the client tick
     * @param partialTick the frame's fraction
     * @return how far its passengers' bodies have dissolved, 0 solid to 1 gone
     */
    double dissolve(long clientTick, float partialTick) {
        return TransportEffectTimeline.dissolve(standard(clientTick, partialTick), committed, cut,
                since(clientTick, partialTick));
    }

    /**
     * @param clientTick the client tick
     * @return whether its passengers are between the two places, and drawn in neither
     */
    boolean hidden(long clientTick) {
        return TransportEffectTimeline.hidden(standard(clientTick), committed, ended);
    }

    /**
     * The scene this frame: every end this viewer was told of that the maker can place. Which of them are drawn is
     * {@link #nearest}'s to say, so a big transport seen from its last pad keeps the stands beside the camera.
     *
     * @param clientTick the client tick
     * @param partialTick the frame's fraction
     * @param maker places each end
     * @return the scene
     */
    TransportScene scene(long clientTick, float partialTick, StandMaker maker) {
        List<TransportScene.Stand> stands = new ArrayList<>();
        boolean fresh = clientTick - heardAt <= QUIET_TICKS;
        for (TransportCycleEvent.Leg leg : legs) {
            float seed = seed(leg.passenger());
            for (boolean arriving : new boolean[] {false, true}) {
                Optional<TransportCycleEvent.End> end = arriving ? leg.to() : leg.from();
                TransportEndTrack track = tracks.get(new EndKey(leg.passenger(), arriving));
                if (end.isEmpty() || track == null) {
                    continue;
                }
                maker.stand(leg.passenger(), arriving, end.get(), track.at(clientTick, partialTick), fresh, seed)
                        .ifPresent(stands::add);
            }
        }
        return new TransportScene(look, standard(clientTick, partialTick), raw(clientTick, partialTick), committed,
                aborted() ? cut : TransportEffectTimeline.NOT_CUT, since(clientTick, partialTick), stands);
    }

    /**
     * The scenes drawn: the {@value #MAX_SCENES} nearest the camera, and of their stands the {@value #MAX_STANDS}
     * nearest, nearest first; a scene left with no stand is not drawn.
     *
     * @param scenes every scene this frame
     * @param camera the camera, in the world
     * @return those drawn
     */
    static List<TransportScene> nearest(List<TransportScene> scenes, Vector3d camera) {
        List<TransportScene> near = new ArrayList<>();
        for (TransportScene scene : scenes) {
            if (!scene.stands().isEmpty()) {
                near.add(scene);
            }
        }
        near.sort(Comparator.comparingDouble(scene -> nearestStand(scene, camera)));
        if (near.size() > MAX_SCENES) {
            near = new ArrayList<>(near.subList(0, MAX_SCENES));
        }
        List<TransportScene.Stand> stands = new ArrayList<>();
        near.forEach(scene -> stands.addAll(scene.stands()));
        if (stands.size() <= MAX_STANDS) {
            return near;
        }
        stands.sort(Comparator.comparingDouble(stand -> stand.feet().distanceSquared(camera)));
        Map<TransportScene.Stand, Boolean> kept = new IdentityHashMap<>();
        stands.subList(0, MAX_STANDS).forEach(stand -> kept.put(stand, true));
        List<TransportScene> drawn = new ArrayList<>();
        for (TransportScene scene : near) {
            List<TransportScene.Stand> left = scene.stands().stream().filter(kept::containsKey).toList();
            if (!left.isEmpty()) {
                drawn.add(new TransportScene(scene.look(), scene.tick(), scene.raw(), scene.committed(), scene.cut(),
                        scene.since(), left));
            }
        }
        return drawn;
    }

    private static double nearestStand(TransportScene scene, Vector3d camera) {
        double best = Double.MAX_VALUE;
        for (TransportScene.Stand stand : scene.stands()) {
            best = Math.min(best, stand.feet().distanceSquared(camera));
        }
        return best;
    }

    /**
     * The transport a passenger's body is drawn by: the one that has dissolved them furthest this frame, a running one
     * before an ended one when they agree, so an abort's fade and a new transport on the same pad hand over without a
     * jump.
     *
     * @param runs every transport followed
     * @param passenger the passenger
     * @param clientTick the client tick
     * @param partialTick the frame's fraction
     * @return the transport, empty when none carries them
     */
    static Optional<TransportRun> carrying(Collection<TransportRun> runs, UUID passenger, long clientTick,
            float partialTick) {
        TransportRun best = null;
        double bestProgress = -1.0;
        for (TransportRun run : runs) {
            if (!run.carries(passenger)) {
                continue;
            }
            double progress = run.dissolve(clientTick, partialTick);
            if (progress > bestProgress + 1e-9 || (Math.abs(progress - bestProgress) <= 1e-9 && best != null
                    && best.ended && !run.ended)) {
                best = run;
                bestProgress = progress;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * The other transports carrying a passenger: their light falls on the body as well as the one it is drawn by.
     *
     * @param runs every transport followed
     * @param chosen the one the body is drawn by
     * @param passenger the passenger
     * @return the others, the shared empty list when there are none, as there nearly always are
     */
    static List<TransportRun> others(Collection<TransportRun> runs, TransportRun chosen, UUID passenger) {
        List<TransportRun> others = null;
        for (TransportRun run : runs) {
            if (run != chosen && run.carries(passenger)) {
                if (others == null) {
                    others = new ArrayList<>(2);
                }
                others.add(run);
            }
        }
        return others == null ? List.of() : others;
    }

    /**
     * @param passenger a passenger
     * @return the seed that sets their beam apart, 0 to 64: the same all the way through
     */
    static float seed(UUID passenger) {
        return (passenger.getLeastSignificantBits() & 0xFFFF) / 1024.0f;
    }

    /** @return whether the server ended it with nobody moved */
    boolean aborted() {
        return cut >= 0.0;
    }

    /**
     * @param passenger an entity's UUID
     * @return whether one of its legs carries them
     */
    boolean carries(UUID passenger) {
        for (TransportCycleEvent.Leg leg : legs) {
            if (leg.passenger().equals(passenger)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param passenger a passenger
     * @return their count of live particles, at most {@code TransporterBeamParticle.MAX_PER_PASSENGER}
     */
    AtomicInteger budget(UUID passenger) {
        return budgets.computeIfAbsent(passenger, key -> new AtomicInteger());
    }

    /**
     * @param x a point in the world
     * @param y the same
     * @param z the same
     * @return the square of its distance to the nearest end told
     */
    double distanceSquared(double x, double y, double z) {
        double best = Double.MAX_VALUE;
        for (TransportCycleEvent.Leg leg : legs) {
            for (Optional<TransportCycleEvent.End> end : List.of(leg.from(), leg.to())) {
                if (end.isPresent()) {
                    WorldPoint at = end.get().at();
                    double dx = at.x() - x;
                    double dy = at.y() - y;
                    double dz = at.z() - z;
                    best = Math.min(best, dx * dx + dy * dy + dz * dz);
                }
            }
        }
        return best;
    }

    /** @return each passenger's ends that this client was told of */
    List<TransportCycleEvent.Leg> legs() {
        return legs;
    }

    TransportCycleEvent.Look look() {
        return look;
    }

    int commitTick() {
        return commitTick;
    }

    boolean committed() {
        return committed;
    }

    boolean ended() {
        return ended;
    }

    long endedAt() {
        return endedAt;
    }

    int lastCueTick() {
        return lastCueTick;
    }

    void lastCueTick(int tick) {
        lastCueTick = tick;
    }

    /** @return the client tick the server last spoke of it on */
    long heardAt() {
        return heardAt;
    }

    /**
     * Keeps where each end stands this tick, for the particles riding it.
     *
     * @param stands the ends placed
     */
    void placed(List<TransportScene.Stand> stands) {
        Map<EndKey, TransportScene.Stand> now = new HashMap<>();
        for (TransportScene.Stand stand : stands) {
            now.put(new EndKey(stand.passenger(), stand.arriving()), stand);
        }
        placed = now;
    }

    /**
     * @param passenger a passenger
     * @param arriving which end
     * @return where it stood at the start of this tick, or null when it is gone or could not be placed
     */
    TransportScene.Stand placed(UUID passenger, boolean arriving) {
        return gone ? null : placed.get(new EndKey(passenger, arriving));
    }

    /** @return whether it is no longer followed: a particle riding it lets go */
    boolean gone() {
        return gone;
    }

    /** Stops following it. */
    void drop() {
        gone = true;
    }
}
