package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.LongSupplier;

/**
 * Speaks Lumen's replies (ADR-0136 D11): a reply is {@linkplain SpeechText prepared} into sentences, each sentence is
 * synthesized in turn, and each clip is queued on the {@link AudioPlayer} the moment it is ready, so the first
 * sentence is heard while the second is still being made. As each clip starts playing, its sentence is sent to the
 * caption listener with when it started and how long it lasts.
 *
 * <p>There is one reply at a time. A new reply, or {@link #cancel()}, stops the current one at once: its sound is
 * cut, its queued clips are dropped and its synthesizer process is stopped through its own {@link CancelToken}. The
 * check that a reply is still current and the queuing of its clip happen under one lock, so a sentence of a replaced
 * reply that finishes synthesizing late is never heard.
 *
 * <p>The text on screen is the reply of record; nothing here changes it, and a reply that cannot be spoken (speech
 * off, no output device, a synthesizer that failed) says so in its {@link Result} and is still read on screen.
 */
public final class Speaker {

    /**
     * What {@link #preview} says, so a player can hear a voice before choosing it. Every word is in at least one of
     * the two lexicons the synthesizer passes ("systems" only in the American one).
     */
    public static final String PREVIEW_LINE = "This is Lumen. All systems are ready, captain.";

    /** How a reply ended. */
    public enum Outcome {
        /** Every sentence was played. */
        SPOKEN,
        /** A new reply or {@link #cancel()} replaced it. */
        CANCELLED,
        /** Speech is off in the player's settings. */
        DISABLED,
        /** Nothing in it was speakable. */
        NOTHING_TO_SAY,
        /** No output device could play it. */
        UNAVAILABLE,
        /** The synthesizer failed; what was already made still plays. */
        FAILED
    }

    /**
     * How a reply ended and why.
     *
     * @param outcome how
     * @param detail why, for the player or a log; empty when there is nothing to add
     * @param cause what the synthesizer failed with, for {@link VoiceProblem} to diagnose; null otherwise
     */
    public record Result(Outcome outcome, String detail, Throwable cause) {

        public Result {
            Objects.requireNonNull(outcome, "outcome");
            detail = detail == null ? "" : detail;
        }

        /**
         * @param outcome how
         * @param detail why
         */
        public Result(Outcome outcome, String detail) {
            this(outcome, detail, null);
        }
    }

    /**
     * One spoken sentence, for a caption.
     *
     * @param replyId the reply it belongs to
     * @param index its place in the reply, from 0
     * @param text what is being said
     * @param startMillis when it started playing, on the speaker's clock
     * @param durationMillis how long it plays
     */
    public record Subtitle(long replyId, int index, String text, long startMillis, long durationMillis) {
    }

    /** Receives captions. */
    @FunctionalInterface
    public interface SubtitleListener {

        /**
         * A sentence has started playing. Called on the playback thread just before the clip is written, so it must
         * hand the caption on and return at once.
         *
         * @param subtitle the sentence
         */
        void show(Subtitle subtitle);
    }

    /**
     * A reply being spoken.
     *
     * @param id its number, as its captions carry
     * @param done completes once, with how it ended
     */
    public record Reply(long id, CompletableFuture<Result> done) {
    }

    private final SpeechSynthesizer synthesizer;
    private final AudioPlayer player;
    private final SubtitleListener subtitles;
    private final LongSupplier clockMillis;
    private long nextId = 1;
    private Run current;

    /**
     * A speaker whose captions are timed by {@link System#nanoTime()}.
     *
     * @param synthesizer makes the clips
     * @param player plays them
     * @param subtitles receives captions
     */
    public Speaker(SpeechSynthesizer synthesizer, AudioPlayer player, SubtitleListener subtitles) {
        this(synthesizer, player, subtitles, () -> System.nanoTime() / 1_000_000L);
    }

    /**
     * @param synthesizer makes the clips
     * @param player plays them
     * @param subtitles receives captions
     * @param clockMillis a monotonic clock in milliseconds, the time base of {@link Subtitle#startMillis()}
     */
    public Speaker(SpeechSynthesizer synthesizer, AudioPlayer player, SubtitleListener subtitles,
            LongSupplier clockMillis) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.player = Objects.requireNonNull(player, "player");
        this.subtitles = Objects.requireNonNull(subtitles, "subtitles");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
    }

    /**
     * Speaks a reply, stopping whatever was being spoken.
     *
     * @param reply the model's reply, markdown and all
     * @param settings the player's voice settings at this moment
     * @return the reply's progress
     */
    public Reply speak(String reply, VoiceSettings settings) {
        Objects.requireNonNull(settings, "settings");
        Run run;
        Run replaced;
        synchronized (this) {
            replaced = current;
            run = new Run(nextId++, settings);
            current = run;
            if (replaced != null) {
                // Ended and stopped under the lock, so no clip of the replaced reply can be queued after this.
                replaced.ended = true;
                player.stop();
            }
        }
        if (replaced != null) {
            settle(replaced, Outcome.CANCELLED, "replaced by a new reply");
        }
        if (!settings.enabled()) {
            end(run, Outcome.DISABLED, "speech is off in the voice settings");
            return run.reply;
        }
        SpeechText.Prepared prepared = SpeechText.prepare(reply);
        if (prepared.isEmpty()) {
            end(run, Outcome.NOTHING_TO_SAY, "");
            return run.reply;
        }
        run.sentences = prepared.sentences();
        synthesize(run, 0);
        return run.reply;
    }

    /**
     * Speaks {@link #PREVIEW_LINE} in the given voice, even while speech is off, so the player can hear it first.
     *
     * @param settings the voice, speed and volume to hear
     * @return the preview's progress
     */
    public Reply preview(VoiceSettings settings) {
        return speak(PREVIEW_LINE, settings.withEnabled(true));
    }

    /**
     * Whether a reply is being made or heard: from {@link #speak} until its last clip has played, been stopped or
     * failed. The wake word listens to nothing while this holds, so Lumen cannot wake itself (ADR-0139).
     *
     * @return whether a reply is under way
     */
    public synchronized boolean speaking() {
        return current != null;
    }

    /** Stops the current reply at once, if there is one. */
    public void cancel() {
        Run run;
        synchronized (this) {
            run = current;
            if (run == null) {
                return;
            }
            current = null;
            run.ended = true;
            player.stop();
        }
        settle(run, Outcome.CANCELLED, "cancelled");
    }

    private void synthesize(Run run, int index) {
        CompletableFuture<Pcm> clip;
        try {
            clip = synthesizer.synthesize(run.sentences.get(index), run.settings, run.cancel);
        } catch (RuntimeException e) {
            end(run, Outcome.FAILED, "the synthesizer failed: " + message(e), e);
            return;
        }
        clip.whenComplete((pcm, error) -> synthesized(run, index, pcm, error));
    }

    private void synthesized(Run run, int index, Pcm pcm, Throwable error) {
        if (error != null) {
            Throwable cause = unwrap(error);
            if (cause instanceof CancelToken.CancelledException || run.cancel.cancelled()) {
                end(run, Outcome.CANCELLED, "cancelled");
            } else {
                end(run, Outcome.FAILED, "the synthesizer failed: " + message(cause), cause);
            }
            return;
        }
        AudioPlayer.Playback playback = null;
        synchronized (this) {
            if (current != run || run.ended) {
                return;
            }
            if (!pcm.isEmpty()) {
                playback = player.play(pcm, run.settings.volume(), "speech-" + run.id + "-" + index);
                run.last = playback;
            }
        }
        if (playback != null) {
            String text = run.sentences.get(index);
            long duration = pcm.durationMillis();
            playback.started().thenRun(() -> caption(run, index, text, duration));
            playback.finished().thenAccept(outcome -> {
                if (outcome == AudioPlayer.Outcome.UNAVAILABLE) {
                    end(run, Outcome.UNAVAILABLE, player.availability().reason());
                }
            });
        }
        if (index + 1 < run.sentences.size()) {
            synthesize(run, index + 1);
        } else {
            whenLastPlays(run);
        }
    }

    private void whenLastPlays(Run run) {
        AudioPlayer.Playback last;
        synchronized (this) {
            last = run.last;
        }
        if (last == null) {
            end(run, Outcome.NOTHING_TO_SAY, "every sentence synthesized to silence");
            return;
        }
        last.finished().thenAccept(outcome -> {
            switch (outcome) {
                case PLAYED -> end(run, Outcome.SPOKEN, "");
                case UNAVAILABLE -> end(run, Outcome.UNAVAILABLE, player.availability().reason());
                default -> end(run, Outcome.CANCELLED, "stopped");
            }
        });
    }

    private void caption(Run run, int index, String text, long duration) {
        synchronized (this) {
            if (current != run || run.ended || !run.settings.subtitles()) {
                return;
            }
        }
        try {
            subtitles.show(new Subtitle(run.id, index, text, clockMillis.getAsLong(), duration));
        } catch (RuntimeException ignored) {
            // A caption that cannot be shown must not stop the sentence being heard; the reply is on screen anyway.
        }
    }

    /** Ends a reply once, if nothing else has: see {@link #settle}. */
    private void end(Run run, Outcome outcome, String detail) {
        end(run, outcome, detail, null);
    }

    private void end(Run run, Outcome outcome, String detail, Throwable cause) {
        synchronized (this) {
            if (run.ended) {
                return;
            }
            run.ended = true;
            if (current == run) {
                current = null;
            }
        }
        settle(run, outcome, detail, cause);
    }

    /**
     * Unless it was spoken, stops an ended reply's synthesizer, then completes its future: whoever acts on the answer
     * finds nothing of the reply still being made. Both happen outside the lock: stopping a process can take a moment,
     * and the caller's own continuations run on this thread.
     */
    private void settle(Run run, Outcome outcome, String detail) {
        settle(run, outcome, detail, null);
    }

    private void settle(Run run, Outcome outcome, String detail, Throwable cause) {
        if (outcome != Outcome.SPOKEN) {
            run.cancel.cancel();
        }
        run.reply.done().complete(new Result(outcome, detail, cause));
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    /** One reply: its sentences, its token, its result and the last clip it queued. */
    private static final class Run {

        final long id;
        final VoiceSettings settings;
        final CancelToken cancel = new CancelToken();
        final Reply reply;
        List<String> sentences = List.of();
        AudioPlayer.Playback last;
        boolean ended;

        Run(long id, VoiceSettings settings) {
            this.id = id;
            this.settings = settings;
            this.reply = new Reply(id, new CompletableFuture<>());
        }
    }
}
