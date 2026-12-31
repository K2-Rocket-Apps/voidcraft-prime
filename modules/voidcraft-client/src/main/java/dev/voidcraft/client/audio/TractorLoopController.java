package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamSample;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Decides when a tractor beam's hum starts, sustains and stops, from the authoritative beams the
 * client already holds (ADR-0073 D5). The tractor counterpart of the engine loop (now {@link
 * EngineSoundController}), and
 * deliberately the same shape: slewed level, separate start and stop thresholds, loudest first under
 * a cap, cut only once silent.
 *
 * <p><b>One loop per emitter.</b> A hum is keyed by the source ship and the emitter's cell, so a
 * beam that re-latches from the same emitter keeps its hum, and two emitters on one hull are two
 * hums. At most {@link #MAX_LOOPS} sound at once; the loudest keep theirs.
 *
 * <p><b>The client never decides that a beam holds.</b> A hum exists because the beam store is
 * drawing a held beam; an ending beam — broken, released, or no longer heard — is not a hum, so its
 * loop winds down. The pitch follows the beam's authoritative strain band, {@link #pitchOf}: a beam
 * working near its limit is audibly higher.
 *
 * <p>Pure and engine-agnostic, single-threaded by contract: the client thread owns an instance, and
 * the platform layer applies the returned commands to real sound instances.
 */
public final class TractorLoopController {

    /** The smallest target level that starts a hum. */
    public static final double START_LEVEL = 0.04;

    /** The level below which a running hum is allowed to wind down; below {@link #START_LEVEL}. */
    public static final double STOP_LEVEL = 0.02;

    /** The most the followed level may move in one client tick, up or down. */
    public static final double SLEW_PER_TICK = 0.2;

    /** The most the followed pitch may move in one client tick, so a band change glides. */
    public static final double PITCH_SLEW_PER_TICK = 0.025;

    /** The hum's volume at full level and full viewer volume. */
    public static final float MAX_VOLUME = 0.6f;

    /** The most hums sounding at once, however many beams are drawn. */
    public static final int MAX_LOOPS = 4;

    /** The hum's pitch at strain band zero. */
    public static final float BASE_PITCH = 0.9f;

    /** How much each strain band raises the pitch. */
    public static final float PITCH_PER_BAND = 0.1f;

    /** What a platform layer should do to one hum. */
    public enum Kind {
        /** Begin the hum for an emitter that had none. */
        START,
        /** Move a running hum to a new volume and pitch. */
        SUSTAIN,
        /** End the hum; it has already faded to silence. */
        STOP
    }

    /**
     * Which hum: the source ship and the emitter's cell on it.
     *
     * @param sourceId the Valkyrien Skies id of the ship the beam leaves
     * @param emitter the emitter's cell centre in that ship's model space
     */
    public record Key(long sourceId, ModelPoint emitter) implements Comparable<Key> {

        private static final Comparator<Key> ORDER = Comparator.comparingLong(Key::sourceId)
                .thenComparingDouble(key -> key.emitter().x())
                .thenComparingDouble(key -> key.emitter().y())
                .thenComparingDouble(key -> key.emitter().z());

        public Key {
            Objects.requireNonNull(emitter, "emitter");
        }

        @Override
        public int compareTo(Key other) {
            return ORDER.compare(this, other);
        }
    }

    /**
     * What one hum should sound like this tick.
     *
     * @param level how loud, in {@code [0, 1]}
     * @param strainBand the beam's authoritative strain band
     */
    public record Hum(double level, int strainBand) {
    }

    /**
     * One instruction for one hum.
     *
     * @param kind what to do
     * @param key the hum
     * @param volume the volume, already damped by the viewer's setting
     * @param pitch the pitch
     */
    public record Command(Kind kind, Key key, float volume, float pitch) {

        public Command {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(key, "key");
        }
    }

    private final Map<Key, Followed> followed = new TreeMap<>();

    /**
     * The hums the drawn beams ask for: one per emitter, from the held beams only.
     *
     * @param beams the beams the store is drawing this tick
     * @return each emitter's hum; an emitter drawing only an ending beam is absent
     */
    public static Map<Key, Hum> humsOf(List<Beam> beams) {
        Objects.requireNonNull(beams, "beams");
        Map<Key, Hum> hums = new TreeMap<>();
        for (Beam beam : beams) {
            if (beam.ending()) {
                continue;
            }
            Key key = new Key(beam.sourceId(), beam.sample().emitter());
            Hum hum = new Hum(beam.intensity(), beam.sample().strainBand());
            hums.merge(key, hum, (a, b) -> a.level() >= b.level() ? a : b);
        }
        return hums;
    }

    /**
     * The pitch a strain band sounds at.
     *
     * @param strainBand the band; clamped to the valid range
     * @return {@link #BASE_PITCH} plus {@link #PITCH_PER_BAND} per band
     */
    public static float pitchOf(int strainBand) {
        int band = Math.max(0, Math.min(TractorBeamSample.MAX_STRAIN_BAND, strainBand));
        return BASE_PITCH + PITCH_PER_BAND * band;
    }

    /**
     * Advances every hum by one client tick.
     *
     * @param hums what each emitter the client hears should sound like; an absent one is silent
     * @param config the viewer's accessibility settings
     * @return the commands to apply this tick, possibly empty
     */
    public List<Command> update(Map<Key, Hum> hums, AccessibilityConfig config) {
        Objects.requireNonNull(hums, "hums");
        Objects.requireNonNull(config, "config");
        Set<Key> wanted = chooseLoudest(hums, config);
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Key, Followed> entry : new ArrayList<>(followed.entrySet())) {
            Key key = entry.getKey();
            Followed current = entry.getValue();
            if (!wanted.contains(key) && current.level() <= STOP_LEVEL) {
                followed.remove(key);
                commands.add(new Command(Kind.STOP, key, 0.0f, (float) current.pitch()));
                continue;
            }
            Hum hum = wanted.contains(key) ? hums.get(key) : null;
            Followed next = current.toward(hum == null ? 0.0 : level(hum), hum == null ? current.pitch()
                    : pitchOf(hum.strainBand()));
            followed.put(key, next);
            commands.add(new Command(Kind.SUSTAIN, key, volumeAt(next.level(), config), (float) next.pitch()));
        }
        for (Key key : wanted) {
            if (!followed.containsKey(key)) {
                Hum hum = hums.get(key);
                Followed next = new Followed(0.0, pitchOf(hum.strainBand())).toward(level(hum),
                        pitchOf(hum.strainBand()));
                followed.put(key, next);
                commands.add(new Command(Kind.START, key, volumeAt(next.level(), config), (float) next.pitch()));
            }
        }
        return List.copyOf(commands);
    }

    /**
     * Cuts every running hum, for a disconnect or on joining a world.
     *
     * @return one {@link Kind#STOP} per hum that was running
     */
    public List<Command> stopAll() {
        List<Command> commands = new ArrayList<>();
        for (Map.Entry<Key, Followed> entry : followed.entrySet()) {
            commands.add(new Command(Kind.STOP, entry.getKey(), 0.0f, (float) entry.getValue().pitch()));
        }
        followed.clear();
        return List.copyOf(commands);
    }

    /**
     * How many hums are running, including any winding down.
     *
     * @return the running hum count
     */
    public int activeLoops() {
        return followed.size();
    }

    private Set<Key> chooseLoudest(Map<Key, Hum> hums, AccessibilityConfig config) {
        List<Key> candidates = new ArrayList<>();
        for (Map.Entry<Key, Hum> entry : hums.entrySet()) {
            double level = level(entry.getValue());
            boolean running = followed.containsKey(entry.getKey());
            boolean audible = config.scaleVolume(MAX_VOLUME * level) > 0.0;
            if (running ? level >= STOP_LEVEL : level >= START_LEVEL && audible) {
                candidates.add(entry.getKey());
            }
        }
        candidates.sort(Comparator.comparingDouble((Key key) -> level(hums.get(key))).reversed()
                .thenComparing(Comparator.naturalOrder()));
        Set<Key> wanted = new HashSet<>();
        for (int index = 0; index < Math.min(MAX_LOOPS, candidates.size()); index++) {
            wanted.add(candidates.get(index));
        }
        return wanted;
    }

    private static double level(Hum hum) {
        if (hum == null || !Double.isFinite(hum.level())) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, hum.level()));
    }

    private static float volumeAt(double level, AccessibilityConfig config) {
        return (float) config.scaleVolume(MAX_VOLUME * level);
    }

    /** A running hum's followed level and pitch. */
    private record Followed(double level, double pitch) {

        Followed toward(double targetLevel, double targetPitch) {
            return new Followed(slew(level, targetLevel, SLEW_PER_TICK), slew(pitch, targetPitch, PITCH_SLEW_PER_TICK));
        }

        private static double slew(double current, double target, double step) {
            if (target > current) {
                return Math.min(target, current + step);
            }
            return Math.max(target, current - step);
        }
    }
}
