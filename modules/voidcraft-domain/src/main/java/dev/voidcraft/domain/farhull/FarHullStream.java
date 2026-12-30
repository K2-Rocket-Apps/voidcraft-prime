package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One player's far-hull motion stream (Issue #999): from the hulls in their dimension this tick, which they are sent,
 * which update is due, and which are gone and why. Pure and per player; the runtime owns one per connected player and
 * forgets it when they leave.
 *
 * <p>A hull is sent while she is beyond the engine's own radius, inside her size-scaled visual range, not hidden by
 * her stealth field, and among the {@link FarHullInterest.Config#maxPerPlayer} largest-looking. An update is due at the
 * distance's interval, at once when the client's extrapolation of the last update would be off by more than
 * {@link FarHullInterest#positionTolerance} or two degrees, when her incarnation or shape revision changed, and
 * when she jumped (then flagged {@link FarHullEntry#DISCONTINUOUS}, and {@link FarHullEntry#ARRIVED} when she jumped
 * into view).
 * Fail closed: a hull absent from this tick's sightings is gone.
 */
public final class FarHullStream {

    private static final double ROTATION_TOLERANCE = Math.toRadians(2);

    /**
     * One hull in the observer's dimension this tick.
     *
     * @param jumped whether she moved by a jump since last tick ({@link FarHullInterest#isJump})
     * @param hidden whether her stealth field hides her from this player
     */
    public record Sighting(long id, int incarnation, int revision, WorldPoint worldAnchor, ModelPoint modelAnchor,
            Rotation rotation, WorldVector velocity, WorldVector angularVelocity, double radius, boolean jumped,
            boolean hidden) {

        public Sighting {
            Objects.requireNonNull(worldAnchor, "worldAnchor");
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(rotation, "rotation");
            Objects.requireNonNull(velocity, "velocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
        }
    }

    private static final class Sent {
        int incarnation;
        int revision;
        long tick;
        WorldPoint position;
        WorldVector velocity;
        Rotation rotation;
        WorldVector angular;
        /** The revision {@link #answered} counts for; another revision starts it again. */
        int answeredRevision = -1;
        /** Bit {@code n}: level {@code n} of {@link #answeredRevision} has been sent to this player. */
        int answered;
    }

    private final Map<Long, Sent> sent = new LinkedHashMap<>();
    private long updates;
    private long gones;

    /**
     * @param tick this tick
     * @param observer the player's eye
     * @param clientMax the player's own visual distance, metres
     * @param config the server's settings
     * @param sightings every hull in the player's dimension this tick
     * @param retired ids known to have been deleted, for the reason a hull is gone
     * @return this tick's entries, gones first
     */
    public List<FarHullEntry> plan(long tick, WorldPoint observer, double clientMax, FarHullInterest.Config config,
            List<Sighting> sightings, Set<Long> retired) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(sightings, "sightings");
        Objects.requireNonNull(retired, "retired");
        Map<Long, Sighting> byId = new HashMap<>();
        List<Sighting> visible = new ArrayList<>();
        Map<Long, Double> distances = new HashMap<>();
        for (Sighting sighting : sightings) {
            byId.put(sighting.id(), sighting);
            double distance = sighting.worldAnchor().distanceTo(observer);
            distances.put(sighting.id(), distance);
            double range = FarHullInterest.range(config, sighting.radius(), clientMax);
            if (!sighting.hidden() && distance > config.innerRadius() && distance <= range) {
                visible.add(sighting);
            }
        }
        visible.sort(Comparator.comparingDouble((Sighting s) -> -(s.radius() / Math.max(1, distances.get(s.id()))))
                .thenComparingLong(Sighting::id));
        if (visible.size() > config.maxPerPlayer()) {
            visible = new ArrayList<>(visible.subList(0, config.maxPerPlayer()));
        }
        Set<Long> keep = new HashSet<>();
        for (Sighting sighting : visible) {
            keep.add(sighting.id());
        }
        List<FarHullEntry> entries = new ArrayList<>();
        for (Iterator<Map.Entry<Long, Sent>> it = sent.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Sent> entry = it.next();
            if (keep.contains(entry.getKey())) {
                continue;
            }
            Sighting now = byId.get(entry.getKey());
            FarHullEntry.Reason reason = now == null
                    ? (retired.contains(entry.getKey()) ? FarHullEntry.Reason.RETIRED : FarHullEntry.Reason.LEFT_RANGE)
                    : now.hidden() ? FarHullEntry.Reason.HIDDEN
                    : now.jumped() ? FarHullEntry.Reason.JUMPED : FarHullEntry.Reason.LEFT_RANGE;
            entries.add(new FarHullEntry.Gone(entry.getKey(), entry.getValue().incarnation, entry.getValue().revision,
                    reason));
            gones++;
            it.remove();
        }
        for (Sighting sighting : visible) {
            Sent last = sent.get(sighting.id());
            double distance = distances.get(sighting.id());
            int flags = 0;
            boolean due;
            if (last == null) {
                due = true;
                if (sighting.jumped()) {
                    flags = FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED;
                }
            } else if (sighting.jumped()) {
                due = true;
                flags = FarHullEntry.DISCONTINUOUS;
            } else {
                due = last.incarnation != sighting.incarnation() || last.revision != sighting.revision()
                        || tick - last.tick >= FarHullInterest.intervalTicks(distance)
                        || drifted(last, sighting, tick, distance);
            }
            if (!due) {
                continue;
            }
            Sent next = last == null ? new Sent() : last;
            next.incarnation = sighting.incarnation();
            next.revision = sighting.revision();
            next.tick = tick;
            next.position = sighting.worldAnchor();
            next.velocity = sighting.velocity();
            next.rotation = sighting.rotation();
            next.angular = sighting.angularVelocity();
            sent.put(sighting.id(), next);
            entries.add(new FarHullEntry.Update(sighting.id(), sighting.incarnation(), sighting.revision(),
                    sighting.worldAnchor(), sighting.modelAnchor(), sighting.rotation(), sighting.velocity(),
                    sighting.angularVelocity(), (float) sighting.radius(), flags));
            updates++;
        }
        return entries;
    }

    private static boolean drifted(Sent last, Sighting now, long tick, double distance) {
        double seconds = (tick - last.tick) / 20.0;
        WorldPoint predicted = last.position.plus(last.velocity.scaled(seconds));
        if (predicted.distanceTo(now.worldAnchor()) > FarHullInterest.positionTolerance(distance)) {
            return true;
        }
        return angleBetween(predictRotation(last.rotation, last.angular, seconds), now.rotation())
                > ROTATION_TOLERANCE;
    }

    /** @return the rotation after turning at a constant world-axis rate for some seconds */
    public static Rotation predictRotation(Rotation from, WorldVector omega, double seconds) {
        double rate = omega.length();
        if (rate * seconds < 1e-9) {
            return from;
        }
        Rotation turn = Rotation.ofAxisAngle(omega.x(), omega.y(), omega.z(), rate * seconds);
        // World-axis turn applied after the existing orientation: q' = turn * from.
        double x = turn.w() * from.x() + turn.x() * from.w() + turn.y() * from.z() - turn.z() * from.y();
        double y = turn.w() * from.y() - turn.x() * from.z() + turn.y() * from.w() + turn.z() * from.x();
        double z = turn.w() * from.z() + turn.x() * from.y() - turn.y() * from.x() + turn.z() * from.w();
        double w = turn.w() * from.w() - turn.x() * from.x() - turn.y() * from.y() - turn.z() * from.z();
        return Rotation.normalized(x, y, z, w);
    }

    /** @return the angle between two orientations, radians */
    public static double angleBetween(Rotation a, Rotation b) {
        double dot = Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w());
        return 2 * Math.acos(Math.min(1, dot));
    }

    /**
     * Whether to answer one shape level this player asked for.
     *
     * @param id the hull
     * @param incarnation the incarnation asked for
     * @param revision the revision asked for
     * @param requested the level asked for
     * @param answered the level her shape holds for it (the nearest, when she lacks the one asked for)
     * @return whether to send {@code answered}
     */
    public boolean answer(long id, int incarnation, int revision, int requested, int answered) {
        Sent hull = sent.get(id);
        if (hull == null || hull.incarnation != incarnation || hull.revision != revision || answered < 0
                || answered > 2) {
            return false;
        }
        if (hull.answeredRevision != revision) {
            hull.answeredRevision = revision;
            hull.answered = 0;
        }
        int bit = 1 << answered;
        // A level she holds is sent whenever it is asked for (a client that lost one asks again). A level she lacks
        // is asked for again every few seconds while the client lacks it, and would be answered with the same
        // substitute every time: it is sent once a revision.
        if (requested != answered && (hull.answered & bit) != 0) {
            return false;
        }
        hull.answered |= bit;
        return true;
    }

    /** @return the ids this player is being sent */
    public Set<Long> sentIds() {
        return Set.copyOf(sent.keySet());
    }

    /** @return the counters, for diagnostics */
    public String describe() {
        return "sent=" + sent.size() + " updates=" + updates + " gones=" + gones;
    }
}
