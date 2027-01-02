package dev.voidcraft.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Client-owned world-space exhaust history; only fresh server-published burns may add a point, and a burn that ends
 * takes its history with it: a cut engine leaves no light behind.
 */
public final class ThrusterTrailHistory {

    public static final int MAX_TRACKS = 24;
    public static final int MAX_POINTS_PER_TRACK = 64;
    public static final int MAX_AGE_TICKS = 120;
    public static final int SUBDIVISIONS_PER_SEGMENT = 2;
    public static final int LAYERS_PER_SEGMENT = 2;
    public static final int MAX_TRAIL_QUADS = MAX_TRACKS * (MAX_POINTS_PER_TRACK - 1)
            * SUBDIVISIONS_PER_SEGMENT * LAYERS_PER_SEGMENT;
    private static final double MIN_SPACING_METRES = 0.30;
    private static final double TELEPORT_METRES = 40.0;
    private static final int SAMPLE_INTERVAL_TICKS = 2;

    private final Map<Key, MutableTrail> trails = new LinkedHashMap<>();
    private long lastAdvanceTick = Long.MIN_VALUE;

    /**
     * The fresh nozzles of a frame, already mapped through that frame's VS transform. The first frame of a tick adds
     * their places; every frame drops the streaks of those that burn no more.
     */
    public void advance(long tick, List<Source> active) {
        Objects.requireNonNull(active, "active");
        if (tick < lastAdvanceTick) {
            clear();
        }
        // In every frame, and every one that burns, not only those that may add a point: past the cap an engine is
        // dimmer, not cut.
        trails.keySet().retainAll(active.stream().map(Key::of).collect(Collectors.toSet()));
        if (tick == lastAdvanceTick) {
            return;
        }
        long previousAdvance = lastAdvanceTick;
        lastAdvanceTick = tick;
        prune(tick);
        // The biggest first, and of two alike the one that already leaves a streak: none is to flicker in and out.
        List<Source> chosen = active.stream().sorted(Comparator.comparingDouble((Source source) ->
                source.kind().radius() * source.sample().magnitude()
                        * (trails.containsKey(Key.of(source)) ? 1.5 : 1.0)).reversed()).limit(MAX_TRACKS).toList();
        Set<Key> kept = chosen.stream().map(Key::of).collect(Collectors.toSet());
        for (Source source : chosen) {
            Key key = Key.of(source);
            MutableTrail trail = trails.get(key);
            if (trail == null) {
                if (trails.size() >= MAX_TRACKS) {
                    // One that is not chosen has to go; there is one, since this one is chosen and not in yet.
                    trails.remove(trails.keySet().stream().filter(other -> !kept.contains(other)).findFirst()
                            .orElseThrow());
                }
                trail = new MutableTrail();
                trails.put(key, trail);
            }
            trail.impaired = source.sample().impaired();
            trail.kind = source.kind();
            boolean continuous = trail.lastSeenTick == previousAdvance;
            trail.add(source.nozzle(), tick, source.sample().magnitude(), continuous);
            trail.lastSeenTick = tick;
        }
    }

    /** Immutable snapshots, with fixed world coordinates that cannot follow a later ship turn. */
    public List<Trail> snapshot(long tick) {
        List<Trail> copy = new ArrayList<>(trails.size());
        for (Map.Entry<Key, MutableTrail> entry : trails.entrySet()) {
            MutableTrail trail = entry.getValue();
            List<Point> points = trail.upToTheNozzle().stream()
                    .filter(point -> tick >= point.tick() && tick - point.tick() < trail.kind.lifeTicks())
                    .toList();
            if (!points.isEmpty()) {
                copy.add(new Trail(entry.getKey().shipId, entry.getKey().actuatorClass,
                        trail.impaired, points, trail.kind));
            }
        }
        return List.copyOf(copy);
    }

    public void forgetShip(long shipId) {
        trails.keySet().removeIf(key -> key.shipId == shipId);
    }

    public void clear() {
        trails.clear();
        lastAdvanceTick = Long.MIN_VALUE;
    }

    private void prune(long tick) {
        for (MutableTrail trail : trails.values()) {
            while (!trail.points.isEmpty()
                    && tick - trail.points.getFirst().tick() >= trail.kind.lifeTicks()) {
                trail.points.removeFirst();
            }
        }
        trails.values().removeIf(trail -> trail.points.isEmpty());
    }

    public record WorldPoint(double x, double y, double z) {
        public WorldPoint {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("nozzle world point must be finite");
            }
        }
    }

    /**
     * What sort of streak an engine leaves. It comes from the engine's block, not from its {@link ActuatorClass}: a
     * lift engine and a main engine are both {@link ActuatorClass#MAIN_ENGINE}, and burn in different colours.
     *
     * @param palette the colours of its flame
     * @param act how it lives, as the picture numbers the sorts of engine
     * @param radius the radius of its nozzle, metres
     * @param flame how far its flame reaches, metres: the flame covers that much of the streak's beginning
     * @param lifeTicks how long what it leaves glows, at most {@link #MAX_AGE_TICKS}
     */
    public record Kind(ThrusterPlumeStyle.Palette palette, int act, double radius, double flame, int lifeTicks) {
        public Kind {
            Objects.requireNonNull(palette, "palette");
            if (!(radius > 0.0) || !(flame > 0.0) || lifeTicks < 1 || lifeTicks > MAX_AGE_TICKS) {
                throw new IllegalArgumentException("a streak needs a width, a flame and a life within the bound");
            }
        }

        /** What is known of an engine from its class alone. */
        static Kind of(ActuatorClass type) {
            return type == ActuatorClass.MAIN_ENGINE
                    ? new Kind(ThrusterPlumeStyle.defaultPalette(type), 2, 0.46, 12.0, MAX_AGE_TICKS)
                    : new Kind(ThrusterPlumeStyle.defaultPalette(type), 0, 0.22, 3.4, MAX_AGE_TICKS);
        }
    }

    public record Source(long shipId, ModelPoint modelAnchor, ActuatorPlumeSample sample,
            WorldPoint nozzle, Kind kind) {
        public Source(long shipId, ModelPoint modelAnchor, ActuatorPlumeSample sample, WorldPoint nozzle) {
            this(shipId, modelAnchor, sample, nozzle, Kind.of(sample.actuatorClass()));
        }

        public Source {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(sample, "sample");
            Objects.requireNonNull(nozzle, "nozzle");
        }
    }

    /**
     * One place exhaust was left.
     *
     * @param run metres flown from the streak's first point to this one; it never changes, so a pattern laid by it
     *            stands still in the world
     */
    public record Point(double x, double y, double z, long tick, double intensity,
            boolean joinsPrevious, double run) {
        public Point(double x, double y, double z, long tick, double intensity, boolean joinsPrevious) {
            this(x, y, z, tick, intensity, joinsPrevious, 0.0);
        }

        public Point(double x, double y, double z, long tick, double intensity) {
            this(x, y, z, tick, intensity, true);
        }
    }

    public record Trail(long shipId, ActuatorClass actuatorClass, boolean impaired,
            List<Point> points, Kind kind) {
        public Trail(long shipId, ActuatorClass actuatorClass, boolean impaired, List<Point> points) {
            this(shipId, actuatorClass, impaired, points, Kind.of(actuatorClass));
        }

        public Trail {
            Objects.requireNonNull(kind, "kind");
            points = List.copyOf(points);
        }
    }

    private record Key(long shipId, ModelPoint modelAnchor, ModelPoint position,
            ModelVector direction, ActuatorClass actuatorClass) {
        private static Key of(Source source) {
            return new Key(source.shipId(), source.modelAnchor(), source.sample().position(),
                    source.sample().thrustDirection(), source.sample().actuatorClass());
        }
    }

    private static final class MutableTrail {
        private final Deque<Point> points = new ArrayDeque<>();
        private boolean impaired;
        private Kind kind;
        private long lastSeenTick = Long.MIN_VALUE;
        private WorldPoint lastObserved;

        /** The points kept and, while the next is not due yet, where the nozzle is now: no gap behind the flame. */
        private List<Point> upToTheNozzle() {
            Point last = points.peekLast();
            if (last == null || last.tick() == lastSeenTick || points.size() >= MAX_POINTS_PER_TRACK) {
                return List.copyOf(points);
            }
            double on = distance(last, lastObserved);
            if (on < MIN_SPACING_METRES) {
                return List.copyOf(points);
            }
            List<Point> all = new ArrayList<>(points);
            all.add(new Point(lastObserved.x(), lastObserved.y(), lastObserved.z(), lastSeenTick, last.intensity(),
                    true, last.run() + on));
            return all;
        }

        private static double distance(Point from, WorldPoint to) {
            double x = to.x() - from.x();
            double y = to.y() - from.y();
            double z = to.z() - from.z();
            return Math.sqrt(x * x + y * y + z * z);
        }

        private void add(WorldPoint nozzle, long tick, double intensity, boolean continuous) {
            Point last = points.peekLast();
            double run = 0.0;
            if (last != null) {
                double displacement = distance(last, nozzle);
                run = last.run() + displacement;
                WorldPoint from = continuous && lastObserved != null
                        ? lastObserved : new WorldPoint(last.x(), last.y(), last.z());
                double stepX = nozzle.x() - from.x();
                double stepY = nozzle.y() - from.y();
                double stepZ = nozzle.z() - from.z();
                lastObserved = nozzle;
                if (stepX * stepX + stepY * stepY + stepZ * stepZ
                        > TELEPORT_METRES * TELEPORT_METRES) {
                    points.clear();
                } else if (continuous && displacement < MIN_SPACING_METRES) {
                    return;
                } else if (continuous && points.size() >= 3 && last.joinsPrevious()
                        && tick - last.tick() < SAMPLE_INTERVAL_TICKS) {
                    // Two client ticks per point retain a five-second moving path inside
                    // the fixed point budget. Keep the first points of each new burn so
                    // a short maneuver still has a drawable segment.
                    return;
                }
            } else {
                lastObserved = nozzle;
            }
            points.addLast(new Point(nozzle.x(), nozzle.y(), nozzle.z(), tick, intensity,
                    continuous && !points.isEmpty(), run));
            while (points.size() > MAX_POINTS_PER_TRACK) {
                points.removeFirst();
            }
        }
    }
}
