package dev.voidcraft.adapter.vs.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Client-owned world-space exhaust history; only fresh server-published burns may add a point, and a burn that ends
 * takes its history with it: a cut engine leaves no light behind.
 */
public final class ThrusterTrailHistory {

    public static final int MAX_TRACKS = 8;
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

    /** One client tick's actual fresh nozzles, already mapped through that frame's VS transform. */
    public void advance(long tick, List<Source> active) {
        Objects.requireNonNull(active, "active");
        if (tick < lastAdvanceTick) {
            clear();
        } else if (tick == lastAdvanceTick) {
            return;
        }
        long previousAdvance = lastAdvanceTick;
        lastAdvanceTick = tick;
        prune(tick);
        // Every one that burns, not only those that may add a point: past the cap an engine is dimmer, not cut.
        trails.keySet().retainAll(active.stream().map(Key::of).collect(Collectors.toSet()));
        int considered = 0;
        for (Source source : active) {
            if (considered++ >= MAX_TRACKS) {
                break;
            }
            Key key = Key.of(source);
            MutableTrail trail = trails.get(key);
            if (trail == null) {
                if (trails.size() >= MAX_TRACKS) {
                    trails.remove(trails.keySet().iterator().next());
                }
                trail = new MutableTrail(source.sample().impaired());
                trails.put(key, trail);
            }
            trail.impaired = source.sample().impaired();
            boolean continuous = trail.lastSeenTick == previousAdvance;
            trail.add(source.nozzle(), tick, source.sample().magnitude(), continuous);
            trail.lastSeenTick = tick;
        }
    }

    /** Immutable snapshots, with fixed world coordinates that cannot follow a later ship turn. */
    public List<Trail> snapshot(long tick) {
        List<Trail> copy = new ArrayList<>(trails.size());
        for (Map.Entry<Key, MutableTrail> entry : trails.entrySet()) {
            List<Point> points = entry.getValue().points.stream()
                    .filter(point -> tick >= point.tick() && tick - point.tick() < MAX_AGE_TICKS)
                    .toList();
            if (!points.isEmpty()) {
                copy.add(new Trail(entry.getKey().shipId, entry.getKey().actuatorClass,
                        entry.getValue().impaired, points));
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
                    && tick - trail.points.getFirst().tick() >= MAX_AGE_TICKS) {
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

    public record Source(long shipId, ModelPoint modelAnchor, ActuatorPlumeSample sample,
            WorldPoint nozzle) {
        public Source {
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(sample, "sample");
            Objects.requireNonNull(nozzle, "nozzle");
        }
    }

    public record Point(double x, double y, double z, long tick, double intensity,
            boolean joinsPrevious) {
        public Point(double x, double y, double z, long tick, double intensity) {
            this(x, y, z, tick, intensity, true);
        }
    }

    public record Trail(long shipId, ActuatorClass actuatorClass, boolean impaired,
            List<Point> points) {
        public Trail {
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
        private long lastSeenTick = Long.MIN_VALUE;
        private WorldPoint lastObserved;

        private MutableTrail(boolean impaired) {
            this.impaired = impaired;
        }

        private void add(WorldPoint nozzle, long tick, double intensity, boolean continuous) {
            Point last = points.peekLast();
            if (last != null) {
                double dx = nozzle.x() - last.x();
                double dy = nozzle.y() - last.y();
                double dz = nozzle.z() - last.z();
                double displacement = Math.sqrt(dx * dx + dy * dy + dz * dz);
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
                    continuous && !points.isEmpty()));
            while (points.size() > MAX_POINTS_PER_TRACK) {
                points.removeFirst();
            }
        }
    }
}
