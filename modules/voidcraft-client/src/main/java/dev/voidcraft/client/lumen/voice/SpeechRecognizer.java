package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import java.util.concurrent.CompletableFuture;

/**
 * Turns what the player said into text, on the player's own machine (ADR-0136 D11). The text joins the conversation
 * exactly as if it had been typed; no audio ever leaves the machine.
 */
public interface SpeechRecognizer {

    /**
     * Transcribes one push-to-talk recording.
     *
     * @param pcm the recording
     * @param cancel stops the recognizer's process at once; the future then completes with
     *     {@link CancelToken.CancelledException}
     * @return the transcript, empty for silence; completes exceptionally when the recognizer fails
     */
    CompletableFuture<String> transcribe(Pcm pcm, CancelToken cancel);
}
