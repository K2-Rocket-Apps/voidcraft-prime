package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Keeps a bounded set of positional loops following the sources that want them.
 *
 * <p>It is the engine loop's method (now {@link EngineSoundController}'s) made reusable for the ship's other
 * sustained sounds (a turret's motor, a reactor's hum, a Nullstar in flight): at most {@code maxLoops} sound at
 * once, each follows its source's level by a bounded step a tick so nothing clicks in or out, and a source that
 * stops asking winds down and is cut only on the update after it reached silence. The caller offers sources
 * nearest first and only those the viewer could hear; a source past the cap is not started, and one already
 * sounding keeps its loop unless a source ahead of it in the order is waiting for a slot, when it winds down to
 * make room.
 *
 * @param <K> what identifies a source from one tick to the next
 */
public final class LoopMixer<K> {

    /** A level below which a loop is silence. */
    static final double SILENT = 0.01;

    /**
     * One source this tick.
     *
     * @param cue the loop it sounds
     * @param level how loud it wants to be, in {@code [0, 1]}
     * @param pitch the pitch it wants
     */
    public record Source(CombatCue cue, double level, float pitch) {

        public Source {
            Objects.requireNonNull(cue, "cue");
            if (!cue.looping()) {
                throw new IllegalArgumentException(cue + " is not a loop");
            }
            if (!(level >= 0.0) || level > 1.0) {
                throw new IllegalArgumentException("level must be in [0, 1], got " + level);
            }
            if (!(pitch >= 0.5f) || pitch > 2.0f) {
                throw new IllegalArgumentException("pitch must be in [0.5, 2], got " + pitch);
            }
        }
    }

    /** What the sound engine's puppet is told to do with one loop. */
    public enum Kind {
        /** Begin the loop. */
        START,
        /** Keep it going at a new volume and pitch. */
        SUSTAIN,
        /** End it. */
        STOP
    }

    /**
     * One instruction.
     *
     * @param <K> the source key
     * @param kind what to do
     * @param key whose loop
     * @param cue the loop's cue
     * @param volume the volume to play at, already scaled by the viewer's setting
     * @param pitch the pitch to play at
     */
    public record Command<K>(Kind kind, K key, CombatCue cue, float volume, float pitch) {
    }

    private static final class Voice {
        final CombatCue cue;
        double level;
        float pitch;
        boolean silentLastTick;

        Voice(CombatCue cue, float pitch) {
            this.cue = cue;
            this.pitch = pitch;
        }
    }

    private final int maxLoops;
    private final double step;
    private final Map<K, Voice> voices = new LinkedHashMap<>();

    /**
     * @param maxLoops the most loops sounding at full membership
     * @param step the most a loop's level moves in one tick
     */
    public LoopMixer(int maxLoops, double step) {
        if (maxLoops <= 0 || !(step > 0.0) || step > 1.0) {
            throw new IllegalArgumentException("a mixer needs a positive cap and a step in (0, 1]");
        }
        this.maxLoops = maxLoops;
        this.step = step;
    }

    /**
     * Advances one tick.
     *
     * @param wanted this tick's sources, nearest first; iteration order decides who gets a free slot
     * @param config the viewer's accessibility settings
     * @return what to do with each loop, in a stable order
     */
    public List<Command<K>> update(Map<K, Source> wanted, AccessibilityConfig config) {
        Objects.requireNonNull(wanted, "wanted");
        Objects.requireNonNull(config, "config");
        List<Command<K>> commands = new ArrayList<>();
        boolean muted = !(config.scaleVolume(1.0) > 0.0);
        // The first maxLoops wanted are the ones that should be sounding. While one of them has no loop and every
        // slot is taken, a loop outside that set is asked to wind down, so a quiet incumbent cannot hold a slot
        // against a source the viewer has just walked up to.
        java.util.Set<K> preferred = new java.util.HashSet<>();
        boolean waiting = false;
        for (Map.Entry<K, Source> entry : wanted.entrySet()) {
            if (preferred.size() >= maxLoops) {
                break;
            }
            if (entry.getValue().level() >= SILENT) {
                preferred.add(entry.getKey());
                waiting |= !voices.containsKey(entry.getKey());
            }
        }
        boolean displace = waiting && voices.size() >= maxLoops;
        Iterator<Map.Entry<K, Voice>> held = voices.entrySet().iterator();
        while (held.hasNext()) {
            Map.Entry<K, Voice> entry = held.next();
            Voice voice = entry.getValue();
            Source source = muted ? null : wanted.get(entry.getKey());
            // A source that changed what it sounds (a turret replaced by another class) is a new loop.
            double target = source != null && source.cue() == voice.cue
                    && !(displace && !preferred.contains(entry.getKey())) ? source.level() : 0.0;
            if (source != null && source.cue() == voice.cue) {
                voice.pitch = source.pitch();
            }
            voice.level += Math.max(-step, Math.min(step, target - voice.level));
            if (voice.level < SILENT && target < SILENT) {
                if (voice.silentLastTick) {
                    commands.add(new Command<>(Kind.STOP, entry.getKey(), voice.cue, 0.0f, voice.pitch));
                    held.remove();
                    continue;
                }
                voice.silentLastTick = true;
            } else {
                voice.silentLastTick = false;
            }
            commands.add(new Command<>(Kind.SUSTAIN, entry.getKey(), voice.cue,
                    (float) config.scaleVolume(voice.level), voice.pitch));
        }
        if (muted) {
            return commands;
        }
        for (Map.Entry<K, Source> entry : wanted.entrySet()) {
            if (voices.size() >= maxLoops) {
                break;
            }
            Source source = entry.getValue();
            if (voices.containsKey(entry.getKey()) || source.level() < SILENT) {
                continue;
            }
            Voice voice = new Voice(source.cue(), source.pitch());
            voice.level = Math.min(step, source.level());
            voices.put(entry.getKey(), voice);
            commands.add(new Command<>(Kind.START, entry.getKey(), voice.cue,
                    (float) config.scaleVolume(voice.level), voice.pitch));
        }
        return commands;
    }

    /**
     * Ends every loop at once, for a disconnect or a level change.
     *
     * @return a stop for each loop that was sounding
     */
    public List<Command<K>> stopAll() {
        List<Command<K>> commands = new ArrayList<>();
        voices.forEach((key, voice) -> commands.add(new Command<>(Kind.STOP, key, voice.cue, 0.0f, voice.pitch)));
        voices.clear();
        return commands;
    }

    /**
     * How many loops are sounding or winding down.
     *
     * @return the live count
     */
    public int sounding() {
        return voices.size();
    }
}
