package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Which set of samples a viewer hears: the recorded set, or the synthesised one it replaced.
 *
 * <p>The owner asked for the weapon sounds to be rebuilt from recordings and for a setting that brings the old ones
 * back. A cue whose sample changed keeps its old files under a second {@code sounds.json} key, {@link
 * #CLASSIC_PREFIX} followed by the cue's own path, and {@link #eventPath} names it. A cue that did not exist before
 * (a hull impact, an alert) has no classic sample: {@code CombatAudio} plans nothing for it in the classic set, and
 * plans a spinal mount and a Nullstar the way they sounded before they had cues of their own. Shield cues are the
 * same in both sets.
 */
public enum SoundSet {

    /** The samples layered from recordings ({@code scripts/render-recorded-sounds.py}). */
    RECORDED,

    /** The synthesised samples shipped before them. */
    CLASSIC;

    /** What a classic sample's {@code sounds.json} key and sound event path start with. */
    public static final String CLASSIC_PREFIX = "classic.";

    private static final Set<CombatCue> CLASSIC_SAMPLES = Collections.unmodifiableSet(EnumSet.of(
            CombatCue.BEAM_DISCHARGE,
            CombatCue.PHASER_FIRE,
            CombatCue.EXPLOSION,
            CombatCue.FLAK_FIRE_LIGHT,
            CombatCue.FLAK_FIRE_STANDARD,
            CombatCue.FLAK_FIRE_CAPITAL,
            CombatCue.FLAK_BURST_LIGHT,
            CombatCue.FLAK_BURST_STANDARD,
            CombatCue.FLAK_BURST_CAPITAL));

    /**
     * The cues that keep an older sample beside the recorded one.
     *
     * @return the cues with a {@code classic.} entry in {@code sounds.json}
     */
    public static Set<CombatCue> classicSamples() {
        return CLASSIC_SAMPLES;
    }

    /**
     * The sound event path of a cue's classic sample.
     *
     * @param cue the cue
     * @return {@code classic.} and the cue's path
     * @throws IllegalArgumentException when the cue keeps no classic sample
     */
    public static String classicPath(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        if (!CLASSIC_SAMPLES.contains(cue)) {
            throw new IllegalArgumentException(cue + " keeps no classic sample");
        }
        return CLASSIC_PREFIX + cue.eventPath();
    }

    /**
     * The sound event a play of a cue uses in this set, when it is not the cue's own.
     *
     * @param cue the cue being played
     * @return the classic sample's path, or empty when this set plays the cue's own event
     */
    public Optional<String> eventPath(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        return this == CLASSIC && CLASSIC_SAMPLES.contains(cue) ? Optional.of(classicPath(cue)) : Optional.empty();
    }
}
