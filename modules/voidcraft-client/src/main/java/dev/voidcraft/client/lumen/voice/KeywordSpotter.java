package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import java.util.concurrent.CompletableFuture;

/**
 * Listens for the wake word in one clip, on the player's own machine (Issue #522, ADR-0138). No audio ever leaves the
 * machine.
 */
public interface KeywordSpotter {

    /**
     * @param pcm the clip, the start of an utterance
     * @param cancel stops the spotter's process at once; the future then completes with
     *     {@link CancelToken.CancelledException}
     * @return whether the wake word was heard; completes exceptionally when the spotter fails
     */
    CompletableFuture<Boolean> spot(Pcm pcm, CancelToken cancel);
}
