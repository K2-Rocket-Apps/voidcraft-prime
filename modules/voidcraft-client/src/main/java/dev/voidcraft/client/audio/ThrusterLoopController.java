package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.Plume;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Decides when a ship's engine burn starts, sustains, and stops sounding, from the authoritative
 * exhaust the client already holds. It is the one genuinely stateful sound in Issue #168.
 *
 * <p><b>One loop per ship, not one per actuator.</b> The input is a single level per ship — see
 * {@link #levelOf} — so twelve firing thrusters on one hull are one sound whose loudness follows how
 * hard the hull is burning. The number of loops in the world is capped at {@link #MAX_LOOPS}, and
 * the loudest hulls keep theirs.
 *
 * <p><b>The client never decides that a ship is burning.</b> A loop exists because the level it is
 * given came from the authoritative plume set, and it winds down when that set stops carrying the
 * ship. Nothing here reads velocity, a key press, or a physics result.
 *
 * <p><b>Clean start and cut.</b> The level a loop follows is slewed, at most {@link #SLEW_PER_TICK}
 * per tick, so a step from silence to full thrust fades in over several ticks rather than clicking
 * in, and a burn that ends winds down to inaudible before the loop is cut. A loop is cut on the
 * update after it reached silence, never while it is still audible, and a start and a stop use
 * separate thresholds so a level hovering near the edge does not flap the loop on and off.
 *
 * <p>Pure and engine-agnostic, single-threaded by contract: the client thread owns an instance, and
 * the platform layer applies the returned commands to real sound instances.
 */
public final class ThrusterLoopController {

    /** The smallest target level that starts a loop. */
    public static final double START_LEVEL = 0.04;

    /** The level below which a running loop is allowed to wind down; below {@link #START_LEVEL}. */
    public static final double STOP_LEVEL = 0.02;

    /** The most the followed level may move in one client tick, up or down. */
    public static final double SLEW_PER_TICK = 0.15;

    /** The loop's volume at full thrust and full viewer volume. */
    public static final float MAX_VOLUME = 0.8f;

    /**
     * The most loops sounding for ships that are burning, however many hulls are in view.
     *
     * <p>A loop displaced by a louder hull winds down rather than cutting, so {@link #activeLoops}
     * can briefly exceed this while it fades.
     */
    public static final int MAX_LOOPS = 6;

    private static final float MIN_PITCH = 0.85f;
    private static final float PITCH_SPAN = 0.3f;

    /** What a platform layer should do to one ship's loop. */
    public enum Kind {
        /** Begin the loop for a ship that had none. */
        START,
        /** Move a running loop to a new volume and pitch. */
        SUSTAIN,
        /** End the loop; it has already faded to silence. */
        STOP
    }

    /**
     * One instruction for one ship's loop.
     *
     * @param kind what to do
     * @param shipId the ship the loop belongs to
     * @param volume the loop's volume, already damped by the viewer's setting
     * @param pitch the loop's pitch
     */
    public record Command(Kind kind, long shipId, float volume, float pitch) {

        public Command {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** Each running loop's followed level, keyed by ship, iterated in ship order. */
    private final Map<Long, Double> followed = new TreeMap<>();

    /**
     * How hard one hull is burning, from the plumes the authoritative set says are alight.
     *
     * <p>The plumes combine as independent light sources, {@code 1 - prod(1 - intensity)}: a second
     * engine always adds to the burn, and however many there are the level saturates at one instead
     * of growing without bound.
     *
     * @param plumes one ship's drawable plumes, possibly empty
     * @return the burn level in {@code [0, 1]}, zero for no plumes
     */
    public static double levelOf(List<Plume> plumes) {
        Objects.requireNonNull(plumes, "plumes");
        double dark = 1.0;
        for (Plume plume : plumes) {
            dark *= 1.0 - plume.intensity();
        }
        return 1.0 - dark;
    }

    /**
     * Advances every loop by one client tick.
     *
     * @param levelsByShip the burn level of every ship the client currently hears an authoritative
     *     exhaust for; a ship that is absent is not burning
     * @param config the viewer's accessibility settings
     * @return the commands to apply this tick, ship order within each kind, possibly empty
     */
    public List<Command> update(Map<Long, Double> levelsByShip, AccessibilityConfig config) {
        Objects.requireNonNull(levelsByShip, "levelsByShip");
        Objects.requireNonNull(config, "config");
        Set<Long> wanted = chooseLoudest(levelsByShip, config);
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Long, Double> entry : new ArrayList<>(followed.entrySet())) {
            long shipId = entry.getKey();
            double current = entry.getValue();
            if (!wanted.contains(shipId) && current <= STOP_LEVEL) {
                followed.remove(shipId);
                commands.add(new Command(Kind.STOP, shipId, 0.0f, pitchAt(current)));
                continue;
            }
            double target = wanted.contains(shipId) ? level(levelsByShip, shipId) : 0.0;
            double next = slew(current, target);
            followed.put(shipId, next);
            commands.add(new Command(Kind.SUSTAIN, shipId, volumeAt(next, config), pitchAt(next)));
        }
        for (long shipId : wanted) {
            if (!followed.containsKey(shipId)) {
                double next = slew(0.0, level(levelsByShip, shipId));
                followed.put(shipId, next);
                commands.add(new Command(Kind.START, shipId, volumeAt(next, config), pitchAt(next)));
            }
        }
        return List.copyOf(commands);
    }

    /**
     * Cuts every running loop, for a disconnect or on joining a world.
     *
     * @return one {@link Kind#STOP} per loop that was running
     */
    public List<Command> stopAll() {
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Long, Double> entry : followed.entrySet()) {
            commands.add(new Command(Kind.STOP, entry.getKey(), 0.0f, pitchAt(entry.getValue())));
        }
        followed.clear();
        return List.copyOf(commands);
    }

    /** Ends one ship's old-origin loop without disturbing any other ship's followed sound. */
    public List<Command> stop(long shipId) {
        Double previous = followed.remove(shipId);
        return previous == null ? List.of()
                : List.of(new Command(Kind.STOP, shipId, 0.0f, pitchAt(previous)));
    }

    /**
     * How many loops are running, including any winding down.
     *
     * @return the running loop count
     */
    public int activeLoops() {
        return followed.size();
    }

    /**
     * The ships that should be sounding loudly this tick: running loops still above the stop
     * threshold and silent ships above the start threshold, loudest first, up to the cap. A running
     * loop that is not chosen winds down instead of being cut.
     */
    private Set<Long> chooseLoudest(Map<Long, Double> levelsByShip, AccessibilityConfig config) {
        List<Long> candidates = new ArrayList<>();
        for (long shipId : levelsByShip.keySet()) {
            double level = level(levelsByShip, shipId);
            boolean running = followed.containsKey(shipId);
            boolean audible = config.scaleVolume(MAX_VOLUME * level) > 0.0;
            if (running ? level >= STOP_LEVEL : level >= START_LEVEL && audible) {
                candidates.add(shipId);
            }
        }
        candidates.sort(Comparator
                .comparingDouble((Long shipId) -> level(levelsByShip, shipId)).reversed()
                .thenComparingLong(shipId -> shipId));
        Set<Long> wanted = new HashSet<>();
        for (int index = 0; index < Math.min(MAX_LOOPS, candidates.size()); index++) {
            wanted.add(candidates.get(index));
        }
        return wanted;
    }

    private static double level(Map<Long, Double> levelsByShip, long shipId) {
        Double level = levelsByShip.get(shipId);
        if (level == null || !Double.isFinite(level)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, level));
    }

    private static double slew(double current, double target) {
        if (target > current) {
            return Math.min(target, current + SLEW_PER_TICK);
        }
        return Math.max(target, current - SLEW_PER_TICK);
    }

    private static float volumeAt(double level, AccessibilityConfig config) {
        return (float) config.scaleVolume(MAX_VOLUME * level);
    }

    private static float pitchAt(double level) {
        return (float) (MIN_PITCH + PITCH_SPAN * level);
    }
}
