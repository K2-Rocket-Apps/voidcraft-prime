package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Objects;

/**
 * One one-shot the client has decided to play: which cue, how loud, at what pitch.
 *
 * <p>Both numbers are already final. Volume has been through the viewer's accessibility damping,
 * so the platform layer hands it to the sound engine unchanged and cannot add a second volume path.
 * Where the sound plays is deliberately not here: each caller already holds the authoritative world
 * position its packet carried, and passes it to the playback call beside this.
 *
 * @param cue the sound to play
 * @param volume the volume to play at, in {@code (0, 1]}
 * @param pitch the pitch multiplier, in the range the sound engine honours, {@code [0.5, 2]}
 */
public record CuePlay(CombatCue cue, float volume, float pitch) {

    private static final float MIN_PITCH = 0.5f;
    private static final float MAX_PITCH = 2.0f;

    public CuePlay {
        Objects.requireNonNull(cue, "cue");
        if (!(volume > 0.0f) || volume > 1.0f) {
            throw new IllegalArgumentException("volume must be in (0, 1], got " + volume);
        }
        if (!(pitch >= MIN_PITCH) || pitch > MAX_PITCH) {
            throw new IllegalArgumentException("pitch must be in [0.5, 2], got " + pitch);
        }
    }
}
