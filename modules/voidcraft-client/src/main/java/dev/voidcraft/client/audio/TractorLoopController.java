package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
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
     * Which loop: the source ship, the emitter's cell on it (for a group, its first emitter's) and which sound.
     *
     * @param sourceId the Valkyrien Skies id of the ship the beam leaves
     * @param emitter the emitter's cell centre in that ship's model space
     * @param cue the loop: {@link CombatCue#TRACTOR_HUM}, or the reel, push or tow beside it
     */
    public record Key(long sourceId, ModelPoint emitter, CombatCue cue) implements Comparable<Key> {

        private static final Comparator<Key> ORDER = Comparator.comparingLong(Key::sourceId)
                .thenComparingDouble(key -> key.emitter().x())
                .thenComparingDouble(key -> key.emitter().y())
                .thenComparingDouble(key -> key.emitter().z())
                .thenComparingInt(key -> key.cue().ordinal());

        public Key {
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(cue, "cue");
        }

        /** The hum of one emitter. */
        public Key(long sourceId, ModelPoint emitter) {
            this(sourceId, emitter, CombatCue.TRACTOR_HUM);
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

    /** Which group an emitter's beam is in aboard its ship, {@code 0} for none (tractor v2's emitter states). */
    @FunctionalInterface
    public interface GroupOf {
        int groupOf(long sourceId, ModelPoint emitter);
    }

    /** Whether a DOCK beam's hull is docked, as the server last said (its DOCKED group event). */
    @FunctionalInterface
    public interface Docked {
        boolean docked(long sourceId, long targetId);
    }

    /**
     * Tractor v2's loops: one hum a group, however many of its beams hold (an emitter of no group hums on its own),
     * the second hum over it while two or more of its beams hold, and beside them the reel while it pulls (or leads a
     * hull to her dock), the push while it pushes and the tow while it tows.
     *
     * @param beams the beams the store is drawing this tick
     * @param groups each beam's group
     * @return each loop, keyed by its group's first emitter
     */
    public static Map<Key, Hum> loopsOf(List<Beam> beams, GroupOf groups) {
        return loopsOf(beams, groups, (source, target) -> false);
    }

    /**
     * As {@link #loopsOf(List, GroupOf)}, knowing which docked hulls are home.
     *
     * @param beams the beams the store is drawing this tick
     * @param groups each beam's group
     * @param docked whether a hull is docked
     * @return each loop, keyed by its group's first emitter
     */
    public static Map<Key, Hum> loopsOf(List<Beam> beams, GroupOf groups, Docked docked) {
        Map<Key, Hum> loops = new TreeMap<>();
        for (Map.Entry<Key, List<Beam>> entry : groupsOf(beams, groups, docked).entrySet()) {
            List<Beam> held = entry.getValue();
            double level = 0.0;
            int band = 0;
            for (Beam beam : held) {
                level = Math.max(level, beam.intensity());
                band = Math.max(band, beam.sample().strainBand());
            }
            if (entry.getKey().cue() == CombatCue.TRACTOR_HUM_SECOND) {
                // As loud as the second-loudest beam: it comes in as the second beam lands.
                level = held.stream().mapToDouble(Beam::intensity).sorted().skip(Math.max(0, held.size() - 2))
                        .findFirst().orElse(0.0);
            }
            loops.put(entry.getKey(), new Hum(level, band));
        }
        return loops;
    }

    /**
     * The beams behind each loop of {@link #loopsOf}, for where it sounds.
     *
     * @param beams the beams the store is drawing this tick
     * @param groups each beam's group
     * @return each loop's held beams
     */
    public static Map<Key, List<Beam>> groupsOf(List<Beam> beams, GroupOf groups) {
        return groupsOf(beams, groups, (source, target) -> false);
    }

    /**
     * The beams behind each loop of {@link #loopsOf(List, GroupOf, Docked)}.
     *
     * @param beams the beams the store is drawing this tick
     * @param groups each beam's group
     * @param docked whether a hull is docked
     * @return each loop's held beams
     */
    public static Map<Key, List<Beam>> groupsOf(List<Beam> beams, GroupOf groups, Docked docked) {
        Objects.requireNonNull(beams, "beams");
        Objects.requireNonNull(groups, "groups");
        Objects.requireNonNull(docked, "docked");
        Map<Key, ModelPoint> firsts = new TreeMap<>();
        Map<Beam, Key> anchors = new java.util.LinkedHashMap<>();
        Map<Key, Integer> grouped = new TreeMap<>();
        for (Beam beam : beams) {
            if (beam.ending()) {
                continue;
            }
            int group = groups.groupOf(beam.sourceId(), beam.sample().emitter());
            Key byGroup = group > 0 ? new Key(beam.sourceId(), new ModelPoint(group, 0.0, 0.0))
                    : new Key(beam.sourceId(), beam.sample().emitter());
            anchors.put(beam, byGroup);
            firsts.merge(byGroup, beam.sample().emitter(), (a, b) -> ORDER_POINTS.compare(a, b) <= 0 ? a : b);
            if (group > 0) {
                grouped.merge(byGroup, 1, Integer::sum);
            }
        }
        Map<Key, List<Beam>> loops = new TreeMap<>();
        for (Map.Entry<Beam, Key> entry : anchors.entrySet()) {
            Beam beam = entry.getKey();
            ModelPoint first = firsts.get(entry.getValue());
            loops.computeIfAbsent(new Key(beam.sourceId(), first), key -> new ArrayList<>()).add(beam);
            if (grouped.getOrDefault(entry.getValue(), 0) >= 2) {
                loops.computeIfAbsent(new Key(beam.sourceId(), first, CombatCue.TRACTOR_HUM_SECOND),
                        key -> new ArrayList<>()).add(beam);
            }
            CombatCue mode = modeLoop(beam.sample().mode());
            if (beam.sample().mode() == TractorMode.DOCK
                    && !docked.docked(beam.sourceId(), beam.sample().targetId())) {
                mode = CombatCue.TRACTOR_REEL;
            }
            if (mode != null) {
                loops.computeIfAbsent(new Key(beam.sourceId(), first, mode), key -> new ArrayList<>()).add(beam);
            }
        }
        return loops;
    }

    private static final Comparator<ModelPoint> ORDER_POINTS = Comparator.comparingDouble(ModelPoint::x)
            .thenComparingDouble(ModelPoint::y).thenComparingDouble(ModelPoint::z);

    /** @return the loop a beam's mode has beside its hum, or {@code null} for none */
    static CombatCue modeLoop(TractorMode mode) {
        return switch (mode) {
            case PULL -> CombatCue.TRACTOR_REEL;
            case PUSH -> CombatCue.TRACTOR_PUSH;
            case TOW -> CombatCue.TRACTOR_TOW;
            default -> null;
        };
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
