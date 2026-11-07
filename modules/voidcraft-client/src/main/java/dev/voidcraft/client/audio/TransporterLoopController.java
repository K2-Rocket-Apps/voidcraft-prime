package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Decides when a transporter core's loops start, sustain and stop (plan sections 15.1 and 15.2, ADR-0152 Amendment
 * 17), from the core's replicated condition, motion and charge: the hum while it is idle, the scan while it locks, the
 * charge while it is locked and beaming, swelling with the capacitor. The same shape as {@link TractorLoopController}:
 * slewed level, separate start and stop thresholds, cut only once silent; but the plan's budget is the nearest four,
 * not the loudest, and one loop an installation.
 *
 * <p>Pure and engine-agnostic, single-threaded by contract: the client thread owns an instance, and the platform layer
 * applies the returned commands to real sound instances.
 */
public final class TransporterLoopController {

    /** The smallest level that starts a loop. */
    public static final double START_LEVEL = 0.04;

    /** The level below which a running loop is allowed to wind down. */
    public static final double STOP_LEVEL = 0.02;

    /** The most the followed level moves in one client tick. */
    public static final double SLEW_PER_TICK = 0.15;

    /** The most the followed pitch moves in one client tick. */
    public static final double PITCH_SLEW_PER_TICK = 0.03;

    /** The most loops sounding at once (plan section 15.2), the nearest first. */
    public static final int MAX_LOOPS = 4;

    /** A loop's volume at full level and full viewer volume. */
    public static final float MAX_VOLUME = 0.7f;

    /** How a core moves, as its {@code motion} block state names it. */
    public enum Motion {
        IDLE,
        CHARGING,
        BEAMING,
        SETTLING,
        TARGETED,
        OBSTRUCTED,
        SCANNING;

        /**
         * @param name a {@code motion} value's name, any case
         * @return the motion; IDLE for a name this client does not know
         */
        public static Motion named(String name) {
            for (Motion motion : values()) {
                if (motion.name().equalsIgnoreCase(name)) {
                    return motion;
                }
            }
            return IDLE;
        }
    }

    /** What a platform layer does to one loop. */
    public enum Kind {
        START,
        SUSTAIN,
        STOP
    }

    /**
     * Which loop: one core, by its ship and cell. One key an installation, so a core changing from hum to charge
     * changes the loop's cue rather than starting a second.
     *
     * @param ship the ship the core is aboard, 0 in the world
     * @param x its cell
     * @param y its cell
     * @param z its cell
     */
    public record Key(long ship, int x, int y, int z) implements Comparable<Key> {

        private static final Comparator<Key> ORDER = Comparator.comparingLong(Key::ship).thenComparingInt(Key::x)
                .thenComparingInt(Key::y).thenComparingInt(Key::z);

        @Override
        public int compareTo(Key other) {
            return ORDER.compare(this, other);
        }
    }

    /**
     * One core as the client sees it this tick.
     *
     * @param lit whether it is lit (ACTIVE or DAMAGED): a dark core is silent
     * @param motion its motion
     * @param charge its capacitor in quarters, 0 to 4
     * @param distanceSquared how far it is from the listener, squared, in blocks
     */
    public record Core(boolean lit, Motion motion, int charge, double distanceSquared) {

        public Core {
            Objects.requireNonNull(motion, "motion");
        }
    }

    /**
     * What one core should sound like.
     *
     * @param cue which loop, or null for none
     * @param level 0 to 1
     * @param pitch its pitch
     */
    public record Sound(CombatCue cue, double level, double pitch) {
    }

    /**
     * One instruction for one loop.
     *
     * @param kind what to do
     * @param key the core
     * @param cue the loop it plays; a START after a STOP of the same key changes the cue
     * @param volume the volume, already scaled by the viewer's setting
     * @param pitch the pitch
     */
    public record Command(Kind kind, Key key, CombatCue cue, float volume, float pitch) {

        public Command {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(cue, "cue");
        }
    }

    private final Map<Key, Followed> followed = new TreeMap<>();

    /**
     * The loop a core asks for (plan section 15.1): the hum idle, the scan locking, the charge locked and through the
     * beam, its level and pitch climbing with the capacitor; nothing while it is dark or settling after the commit.
     *
     * @param core the core
     * @return its loop
     */
    public static Sound soundOf(Core core) {
        if (!core.lit()) {
            return new Sound(null, 0.0, 1.0);
        }
        int charge = Math.max(0, Math.min(4, core.charge()));
        return switch (core.motion()) {
            case IDLE -> new Sound(CombatCue.TRANSPORTER_CORE_HUM, 1.0, 1.0);
            case SCANNING -> new Sound(CombatCue.TRANSPORTER_SENSOR_SCAN, 1.0, 1.0);
            case CHARGING -> new Sound(CombatCue.TRANSPORTER_CHARGE, 0.4 + 0.15 * charge, 0.8 + 0.1 * charge);
            case BEAMING -> new Sound(CombatCue.TRANSPORTER_CHARGE, 1.0, 1.25);
            default -> new Sound(null, 0.0, 1.0);
        };
    }

    /**
     * Advances every loop by one client tick.
     *
     * @param cores every core the client can hear, by key
     * @param config the viewer's accessibility settings
     * @return the commands to apply this tick
     */
    public List<Command> update(Map<Key, Core> cores, AccessibilityConfig config) {
        Objects.requireNonNull(cores, "cores");
        Objects.requireNonNull(config, "config");
        Set<Key> wanted = chooseNearest(cores, config);
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Key, Followed> entry : new ArrayList<>(followed.entrySet())) {
            Key key = entry.getKey();
            Followed current = entry.getValue();
            Sound sound = wanted.contains(key) ? soundOf(cores.get(key)) : null;
            boolean changed = sound != null && sound.cue() != current.cue();
            if ((sound == null || changed) && current.level() <= STOP_LEVEL) {
                followed.remove(key);
                commands.add(new Command(Kind.STOP, key, current.cue(), 0.0f, (float) current.pitch()));
                continue;
            }
            // A core changing loops winds the old one down first, then starts the new.
            double target = sound == null || changed ? 0.0 : sound.level();
            double pitch = sound == null || changed ? current.pitch() : sound.pitch();
            Followed next = current.toward(target, pitch);
            followed.put(key, next);
            commands.add(new Command(Kind.SUSTAIN, key, next.cue(), volumeAt(next.level(), config),
                    (float) next.pitch()));
        }
        for (Key key : wanted) {
            if (!followed.containsKey(key)) {
                Sound sound = soundOf(cores.get(key));
                Followed next = new Followed(sound.cue(), 0.0, sound.pitch()).toward(sound.level(), sound.pitch());
                followed.put(key, next);
                commands.add(new Command(Kind.START, key, sound.cue(), volumeAt(next.level(), config),
                        (float) next.pitch()));
            }
        }
        return List.copyOf(commands);
    }

    /**
     * Cuts every running loop, for a disconnect, a dimension change or joining a world.
     *
     * @return one STOP a running loop
     */
    public List<Command> stopAll() {
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Key, Followed> entry : followed.entrySet()) {
            commands.add(new Command(Kind.STOP, entry.getKey(), entry.getValue().cue(), 0.0f,
                    (float) entry.getValue().pitch()));
        }
        followed.clear();
        return List.copyOf(commands);
    }

    /** @return how many loops are running, those winding down included */
    public int activeLoops() {
        return followed.size();
    }

    private Set<Key> chooseNearest(Map<Key, Core> cores, AccessibilityConfig config) {
        List<Key> candidates = new ArrayList<>();
        for (Map.Entry<Key, Core> entry : cores.entrySet()) {
            Sound sound = soundOf(entry.getValue());
            if (sound.cue() == null || !Double.isFinite(entry.getValue().distanceSquared())
                    || !CombatAudio.audible(sound.cue(), entry.getValue().distanceSquared())) {
                continue;
            }
            boolean running = followed.containsKey(entry.getKey());
            boolean audible = config.scaleVolume(MAX_VOLUME * sound.level()) > 0.0;
            if (running ? sound.level() >= STOP_LEVEL : sound.level() >= START_LEVEL && audible) {
                candidates.add(entry.getKey());
            }
        }
        candidates.sort(Comparator.comparingDouble((Key key) -> cores.get(key).distanceSquared())
                .thenComparing(Comparator.naturalOrder()));
        return new HashSet<>(candidates.subList(0, Math.min(MAX_LOOPS, candidates.size())));
    }

    private static float volumeAt(double level, AccessibilityConfig config) {
        return (float) config.scaleVolume(MAX_VOLUME * level);
    }

    /** A running loop: its cue, followed level and pitch. */
    private record Followed(CombatCue cue, double level, double pitch) {

        Followed toward(double targetLevel, double targetPitch) {
            return new Followed(cue, slew(level, targetLevel, SLEW_PER_TICK),
                    slew(pitch, targetPitch, PITCH_SLEW_PER_TICK));
        }

        private static double slew(double current, double target, double step) {
            return target > current ? Math.min(target, current + step) : Math.max(target, current - step);
        }
    }
}
