package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import java.util.concurrent.CompletableFuture;

/**
 * Speaks text in the player's chosen voice, on the player's own machine (ADR-0136 D11). One call is one sentence or
 * so; {@link Speaker} splits a reply and calls this once a piece.
 */
public interface SpeechSynthesizer {

    /**
     * Synthesizes one piece of speech.
     *
     * @param text what to say, plain words (see {@link SpeechText})
     * @param settings the voice and speed; volume is applied at playback, not here
     * @param cancel stops the synthesizer's process at once; the future then completes with
     *     {@link CancelToken.CancelledException}
     * @return the clip, empty when there was nothing to say; completes exceptionally when the synthesizer fails
     */
    CompletableFuture<Pcm> synthesize(String text, VoiceSettings settings, CancelToken cancel);
}
