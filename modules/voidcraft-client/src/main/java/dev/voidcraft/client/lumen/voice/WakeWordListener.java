package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Hands-free Lumen (Issue #522, ADR-0139): while it is wanted, a continuous capture is cut into utterances, an
 * utterance that may hold the wake word is given to the keyword spotter, and one the spotter hears it in is transcribed
 * and checked by {@link WakeWord}. Only then is the order after the wake word handed on, exactly as push-to-talk hands
 * on what it heard. Everything runs on the player's machine; no audio leaves it.
 *
 * <p><b>When it listens.</b> The caller says, once a client tick through {@link #update(boolean)}, whether it should.
 * The Fabric client wants it only while the setting is on, voice is installed, the player is aboard a ship whose
 * computer works, and push-to-talk is not using the microphone. When it is not wanted the microphone is closed, work in
 * flight is cancelled and everything heard is dropped.
 *
 * <p><b>Never its own voice.</b> Nothing is listened to while Lumen is {@linkplain Speaker#speaking() speaking}, nor
 * for {@value #SELF_TAIL_MILLIS} ms after, the time a room's echo and the output line's buffer take to die away. An
 * utterance Lumen starts speaking over is dropped, so a reply, an announcement or an alert aloud can neither wake
 * Lumen nor end up in an order.
 *
 * <p><b>Nor its chime.</b> The activation chime and the spoken acknowledgement (Issue #526) are <i>cues</i>: while one
 * sounds, and for a moment after, the room is not listened to unless the player was already in the middle of a
 * sentence, which then keeps being heard to its end. So a cue can never start an utterance, wake Lumen or become an
 * order, and the chime that answers "Lumen" mid-sentence does not cut off the order after it. A cue does not stop work
 * in flight, and while the acknowledgement plays the follow-up window waits for it to finish.
 *
 * <p><b>Bounded.</b> At most one spotter or recognizer process runs at a time, and spotter runs start at least
 * {@value #MIN_SPOT_GAP_MILLIS} ms apart. An utterance that ends while one is still running is let go.
 *
 * <p><b>False wakes.</b> A spotter detection whose transcript does not open with the wake word is dropped and counted.
 * {@value #FALSE_WAKE_LIMIT} within {@value #FALSE_WAKE_WINDOW_MILLIS} ms pause listening for
 * {@value #COOLDOWN_MILLIS} ms, with one notice: a noisy room should not keep the processor busy.
 *
 * <p><b>Failures.</b> A microphone that will not open, or stops, and a spotter that fails
 * {@value #SPOTTER_FAILURE_LIMIT} times in a row, close the capture and try again after {@value #RETRY_MILLIS} ms. The
 * first failure of a run of them is reported once.
 *
 * <p><b>Threads.</b> Frames arrive on the capture's thread, results on the voice executor, {@link #update} on the
 * client thread. State is held under this object's lock. The capture is started and stopped outside it, because
 * stopping waits for the capture thread, which takes the lock to deliver frames. {@link Events} are called under the
 * lock and must only hand the event on.
 */
public final class WakeWordListener {

    /** Quiet after Lumen stops speaking before anything is listened to again. */
    public static final long SELF_TAIL_MILLIS = 800;

    /** How long the wake word said alone waits for the order. */
    public static final long FOLLOW_UP_MILLIS = 6_000;

    /** The least time between two spotter runs. */
    public static final long MIN_SPOT_GAP_MILLIS = 1_500;

    /** How long after a failure the microphone is tried again. */
    public static final long RETRY_MILLIS = 30_000;

    /** False wakes that pause listening. */
    public static final int FALSE_WAKE_LIMIT = 3;

    /** The window those false wakes are counted in. */
    public static final long FALSE_WAKE_WINDOW_MILLIS = 60_000;

    /** How long listening pauses after them. */
    public static final long COOLDOWN_MILLIS = 30_000;

    /** Spotter failures in a row that close the capture. */
    public static final int SPOTTER_FAILURE_LIMIT = 3;

    /**
     * How long a capture that has delivered nothing but digital silence listens before its status line says so
     * ({@link VoiceProblem#SILENT_PEAK}). It is only said there, not in the conversation: a microphone with the noise
     * suppression many laptops apply (this one's AMD array among them, Issue #526) also delivers digital silence in a
     * quiet room, so silence alone does not prove a muted microphone, but a player who has been talking and reads it
     * has their answer.
     */
    public static final long SILENT_MICROPHONE_MILLIS = 60_000;

    /** The continuous capture, {@link MicrophoneCapture}'s stream in the client. */
    public interface Microphone {

        /**
         * @param sink where the audio goes, at 16 kHz mono
         * @return ready, or why not
         */
        AudioAvailability start(MicrophoneCapture.FrameSink sink);

        /** @return whether the capture is still delivering */
        boolean capturing();

        /** Stops it and releases the device. */
        void stop();
    }

    /** What the player is told. Called under the listener's lock: hand the event on, do nothing slow. */
    public interface Events {

        /** The microphone opened for the wake word. */
        void listening();

        /** The spotter heard the wake word; the utterance is being transcribed. */
        void woke();

        /** The wake word was said alone; the next utterance is the order. */
        void awaiting();

        /**
         * An order, the words after the wake word.
         *
         * @param text what to say to Lumen
         */
        void order(String text);

        /**
         * A line for the conversation, such as why the wake word stopped listening.
         *
         * @param text the line
         */
        void notice(String text);

        /**
         * A failure: the microphone, the spotter or the transcription. Its headline goes to the conversation and its
         * detail with it.
         *
         * @param problem what failed and why
         */
        default void problem(VoiceProblem problem) {
            notice(problem.headline());
        }
    }

    /** One utterance's work: spotting it, then transcribing it. */
    private static final class Job {
        final CancelToken cancel = new CancelToken();
        final boolean followUp;
        /** Whether it spots only what came before a pause in an utterance that may go on. */
        final boolean early;
        /** How much audio the spotter was given. */
        long spottedMillis;
        Pcm whole;
        boolean heard;
        boolean transcribing;

        Job(boolean followUp) {
            this(followUp, false);
        }

        Job(boolean followUp, boolean early) {
            this.followUp = followUp;
            this.early = early;
        }
    }

    private final Microphone microphone;
    private final KeywordSpotter spotter;
    private final SpeechRecognizer recognizer;
    private final BooleanSupplier speaking;
    private final BooleanSupplier cueing;
    private final LongSupplier clock;
    private final Events events;
    private final UtteranceDetector detector;
    private final ArrayDeque<Long> falseWakeTimes = new ArrayDeque<>();

    private boolean running;
    private boolean pendingStop;
    private boolean closed;
    private long generation;
    private long retryAt = Long.MIN_VALUE;
    private boolean failureReported;
    private String lastFailure = "";
    private long lastSpoke = Long.MIN_VALUE / 2;
    private long lastSpotAt = Long.MIN_VALUE / 2;
    private long followUpUntil = Long.MIN_VALUE;
    private long cooldownUntil = Long.MIN_VALUE;
    private int spotterFailures;
    private long openedAt;
    private int loudestSinceOpened;
    private int falseWakes;
    private int wakes;
    private Job job;
    private boolean decided;
    private Job owned;
    private boolean followUpUtterance;
    /** The latest utterance that ended while a job was in flight: the order after "Lumen" said alone. */
    private Pcm held;
    private long heldStartedAt;

    /**
     * @param microphone the continuous capture
     * @param spotter the keyword spotter
     * @param recognizer the speech recognizer push-to-talk uses
     * @param speaking whether Lumen is speaking now
     * @param clock milliseconds, monotonic
     * @param events what the player is told
     */
    public WakeWordListener(Microphone microphone, KeywordSpotter spotter, SpeechRecognizer recognizer,
            BooleanSupplier speaking, LongSupplier clock, Events events) {
        this(microphone, spotter, recognizer, speaking, clock, events, new UtteranceDetector());
    }

    /**
     * @param microphone the continuous capture
     * @param spotter the keyword spotter
     * @param recognizer the speech recognizer push-to-talk uses
     * @param speaking whether Lumen is speaking now
     * @param clock milliseconds, monotonic
     * @param events what the player is told
     * @param detector how the stream is cut into utterances
     */
    public WakeWordListener(Microphone microphone, KeywordSpotter spotter, SpeechRecognizer recognizer,
            BooleanSupplier speaking, LongSupplier clock, Events events, UtteranceDetector detector) {
        this(microphone, spotter, recognizer, speaking, () -> false, clock, events, detector);
    }

    /**
     * @param microphone the continuous capture
     * @param spotter the keyword spotter
     * @param recognizer the speech recognizer push-to-talk uses
     * @param speaking whether Lumen is speaking now
     * @param cueing whether a cue (the chime, the acknowledgement) is sounding now or its echo is dying away
     * @param clock milliseconds, monotonic
     * @param events what the player is told
     * @param detector how the stream is cut into utterances
     */
    public WakeWordListener(Microphone microphone, KeywordSpotter spotter, SpeechRecognizer recognizer,
            BooleanSupplier speaking, BooleanSupplier cueing, LongSupplier clock, Events events,
            UtteranceDetector detector) {
        this.microphone = Objects.requireNonNull(microphone, "microphone");
        this.spotter = Objects.requireNonNull(spotter, "spotter");
        this.recognizer = Objects.requireNonNull(recognizer, "recognizer");
        this.speaking = Objects.requireNonNull(speaking, "speaking");
        this.cueing = Objects.requireNonNull(cueing, "cueing");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.events = Objects.requireNonNull(events, "events");
        this.detector = Objects.requireNonNull(detector, "detector");
    }

    /**
     * Once a client tick: opens the microphone when the wake word is wanted and closes it when it is not, notices a
     * capture that stopped, and retries a failed one after {@value #RETRY_MILLIS} ms.
     *
     * @param wanted whether the wake word should be listening now
     */
    public void update(boolean wanted) {
        update(wanted, wanted);
    }

    /**
     * Once a client tick: opens the microphone when the wake word is wanted and closes it when it is not, notices a
     * capture that stopped, and retries a failed one after {@value #RETRY_MILLIS} ms.
     *
     * @param wanted whether the wake word should be listening now
     * @param enabled whether the player has the wake word turned on at all. Only turning it off forgets a failure, so
     *     a pause for push-to-talk or a step off the ship does not retry a broken microphone or spotter at once, or
     *     report it again.
     */
    public void update(boolean wanted, boolean enabled) {
        boolean stop = false;
        boolean start = false;
        long startGeneration = 0;
        synchronized (this) {
            long now = clock.getAsLong();
            if (pendingStop) {
                pendingStop = false;
                stop = true;
            }
            if (closed || !wanted) {
                if (running) {
                    halt();
                    stop = true;
                }
                if (!enabled) {
                    // Turned off: a failure is reported again, and tried at once, when it is turned on again.
                    failureReported = false;
                    retryAt = Long.MIN_VALUE;
                    lastFailure = "";
                }
            } else if (running) {
                if (!microphone.capturing()) {
                    halt();
                    stop = true;
                    fail(now, "the microphone stopped", new VoiceProblem(VoiceProblem.Stage.MICROPHONE,
                            "The microphone is unavailable: it stopped delivering sound.", "The microphone the"
                                    + " wake word was listening on stopped (unplugged, or taken by another program). "
                                    + retrying()));
                }
            } else if (now >= retryAt) {
                generation++;
                startGeneration = generation;
                start = true;
            }
        }
        if (stop) {
            microphone.stop();
        }
        if (start) {
            long mine = startGeneration;
            AudioAvailability opened;
            try {
                opened = microphone.start(frames -> frames(mine, frames));
            } catch (RuntimeException failed) {
                opened = AudioAvailability.unavailable(failed.getClass().getSimpleName() + ": "
                        + failed.getMessage());
            }
            boolean release = false;
            synchronized (this) {
                if (opened.available() && !closed && generation == mine) {
                    running = true;
                    openedAt = clock.getAsLong();
                    loudestSinceOpened = 0;
                    if (failureReported) {
                        events.notice("The wake word is listening again.");
                    }
                    failureReported = false;
                    lastFailure = "";
                    events.listening();
                } else {
                    release = opened.available();
                    if (!opened.available()) {
                        fail(clock.getAsLong(), opened.reason(), VoiceProblem.of(VoiceProblem.Stage.MICROPHONE,
                                opened.reason() + ". " + retrying()));
                    }
                }
            }
            if (release) {
                microphone.stop();
            }
        }
    }

    /** Closes the microphone and cancels everything for good; the game is closing or the player left. */
    public void shutdown() {
        synchronized (this) {
            closed = true;
        }
        update(false, false);
    }

    /** @return whether the microphone is open for the wake word */
    public synchronized boolean listening() {
        return running;
    }

    /** @return how many times the wake word was heard and confirmed */
    public synchronized int wakes() {
        return wakes;
    }

    /** @return how many detections the transcript did not confirm */
    public synchronized int falseWakes() {
        return falseWakes;
    }

    /** @return a line of state for the settings screen */
    public synchronized String status() {
        long now = clock.getAsLong();
        String counts = " (" + wakes + " heard, " + falseWakes + " false wakes ignored)";
        if (!running) {
            return lastFailure.isEmpty() ? "off" : "not listening: " + lastFailure + "; trying again shortly";
        }
        if (now < cooldownUntil) {
            return "paused after false wakes, " + Math.max(1, (cooldownUntil - now + 999) / 1000) + " s" + counts;
        }
        if (loudestSinceOpened <= VoiceProblem.SILENT_PEAK && now - openedAt >= SILENT_MICROPHONE_MILLIS) {
            return "listening; the microphone has heard only silence for " + (now - openedAt) / 1000
                    + " s (if you have been talking, check Windows' input device and its noise suppression)"
                    + counts;
        }
        if (job != null) {
            return (job.transcribing ? "transcribing" : "checking for the wake word") + counts;
        }
        if (now < followUpUntil) {
            return "waiting for your order" + counts;
        }
        if (now - lastSpoke < SELF_TAIL_MILLIS) {
            return "not listening while Lumen speaks" + counts;
        }
        return "listening for \"" + WakeWord.WORD + "\"" + counts;
    }

    /** One stretch of the stream, on the capture thread. */
    private synchronized void frames(long from, short[] samples) {
        if (!running || from != generation) {
            return;
        }
        long now = clock.getAsLong();
        if (loudestSinceOpened <= VoiceProblem.SILENT_PEAK) {
            for (short sample : samples) {
                loudestSinceOpened = Math.max(loudestSinceOpened, Math.abs(sample));
            }
        }
        if (speaking.getAsBoolean()) {
            lastSpoke = now;
        }
        if (now - lastSpoke < SELF_TAIL_MILLIS || now < cooldownUntil) {
            mute();
            return;
        }
        if (cueing.getAsBoolean() && !detector.inUtterance()) {
            // A cue is sounding: the room is not heard, so the cue cannot start an utterance. A follow-up window open
            // while the acknowledgement plays waits for it, so the player's six seconds start when it has finished.
            if (followUpUntil > now) {
                followUpUntil = Math.max(followUpUntil, now + FOLLOW_UP_MILLIS);
            }
            return;
        }
        List<UtteranceDetector.Event> cut = detector.accept(samples);
        for (UtteranceDetector.Event event : cut) {
            if (event instanceof UtteranceDetector.Event.Head head) {
                head(head.audio(), head.early(), now - head.sinceStartMillis(), now);
            } else if (event instanceof UtteranceDetector.Event.Ended ended) {
                ended(ended.audio(), now - ended.sinceStartMillis(), now);
            }
        }
    }

    /** The start of an utterance still going on: spot it now, while the player finishes the sentence. */
    private void head(Pcm audio, boolean early, long startedAt, long now) {
        if (decided) {
            return;
        }
        decided = true;
        // The window holds a sentence that began in it, however long it then takes to be heard.
        if (startedAt < followUpUntil) {
            followUpUtterance = true;
        } else if (canSpot(now)) {
            owned = new Job(false, early);
            job = owned;
            spot(owned, audio, now);
        }
    }

    private void ended(Pcm audio, long startedAt, long now) {
        Job mine = owned;
        // An utterance no job took at its head (the spotter was busy, or it never had one) is decided now, whole: it
        // may be the order after "Lumen" said alone, if it began in the window that opened while it was going on.
        boolean followUp = followUpUtterance || (mine == null && startedAt < followUpUntil);
        boolean undecided = mine == null;
        decided = false;
        owned = null;
        followUpUtterance = false;
        if (followUp) {
            followUpUntil = Long.MIN_VALUE;
            if (job == null) {
                followUp(audio);
            } else {
                hold(audio, startedAt);
            }
            return;
        }
        if (undecided) {
            if (canSpot(now)) {
                Job next = new Job(false);
                next.whole = audio;
                job = next;
                spot(next, audio, now);
            } else if (job != null) {
                hold(audio, startedAt);
            }
            return;
        }
        if (mine != null && job == mine) {
            mine.whole = audio;
            if (mine.heard) {
                transcribe(mine);
            }
        } else if (job != null) {
            hold(audio, startedAt);
        }
    }

    /**
     * Keeps the latest utterance that ended while another was still being checked. If that other turns out to be
     * "Lumen" said alone, this one is the order: "Lumen … raise shields" is not lost to the second or two the check
     * takes. Anything else drops it.
     */
    private void hold(Pcm audio, long startedAt) {
        held = audio;
        heldStartedAt = startedAt;
    }

    private void followUp(Pcm audio) {
        Job next = new Job(true);
        next.whole = audio;
        job = next;
        transcribe(next);
    }

    private boolean canSpot(long now) {
        return job == null && now - lastSpotAt >= MIN_SPOT_GAP_MILLIS && now >= cooldownUntil;
    }

    private void spot(Job spotting, Pcm audio, long now) {
        lastSpotAt = now;
        spotting.spottedMillis = audio.durationMillis();
        CompletableFuture<Boolean> heard;
        try {
            heard = spotter.spot(audio, spotting.cancel);
        } catch (RuntimeException failed) {
            heard = CompletableFuture.failedFuture(failed);
        }
        long from = generation;
        heard.whenComplete((yes, failure) -> spotted(from, spotting, yes, failure));
    }

    private synchronized void spotted(long from, Job spotting, Boolean yes, Throwable failure) {
        if (from != generation || job != spotting) {
            return;
        }
        if (failure != null) {
            job = null;
            held = null;
            Throwable cause = unwrap(failure);
            if (cause instanceof CancelToken.CancelledException) {
                return;
            }
            spotterFailures++;
            Optional<VoiceProblem> problem = VoiceProblem.of(VoiceProblem.Stage.WAKE_WORD, cause);
            if (spotterFailures == 1) {
                problem.ifPresent(events::problem);
            }
            if (spotterFailures >= SPOTTER_FAILURE_LIMIT) {
                // Closed on the next update, outside the lock; stopping here would wait on the capture thread.
                String reason = "the wake-word spotter failed " + spotterFailures + " times in a row";
                fail(clock.getAsLong(), reason, new VoiceProblem(VoiceProblem.Stage.WAKE_WORD,
                        "The wake word is not listening: " + reason + ".", problem.map(VoiceProblem::detail)
                                .orElse(message(cause)) + "\n" + retrying()));
                spotterFailures = 0;
                pendingStop = true;
                halt();
            }
            return;
        }
        spotterFailures = 0;
        if (!Boolean.TRUE.equals(yes)) {
            job = null;
            held = null;
            if (spotting.early && spotting.whole != null
                    && spotting.whole.durationMillis() > spotting.spottedMillis + UtteranceDetector.FRAME_MILLIS) {
                // Only what came before a pause was spotted, and the utterance has since ended with more sound in it
                // ("Okay … Lumen."): the whole is spotted once more, at once. One that only fell quiet is not.
                Job again = new Job(false);
                again.whole = spotting.whole;
                job = again;
                spot(again, again.whole, clock.getAsLong());
            } else if (spotting.early && owned == spotting) {
                // The player is still going on: "Okay … Lumen, set course" is spotted again, whole, when it ends.
                owned = null;
                decided = false;
            }
            return;
        }
        spotting.heard = true;
        events.woke();
        if (spotting.whole != null) {
            transcribe(spotting);
        }
    }

    private void transcribe(Job hearing) {
        hearing.transcribing = true;
        CompletableFuture<String> words;
        try {
            words = recognizer.transcribe(hearing.whole, hearing.cancel);
        } catch (RuntimeException failed) {
            words = CompletableFuture.failedFuture(failed);
        }
        long from = generation;
        words.whenComplete((text, failure) -> transcribed(from, hearing, text, failure));
    }

    private synchronized void transcribed(long from, Job hearing, String text, Throwable failure) {
        if (from != generation || job != hearing) {
            return;
        }
        job = null;
        long now = clock.getAsLong();
        Pcm next = held;
        long nextStartedAt = heldStartedAt;
        held = null;
        if (failure != null) {
            // The cause is kept: a recognizer that cannot start is told apart from one that heard nothing.
            VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, failure).ifPresent(events::problem);
            return;
        }
        if (hearing.followUp) {
            String order = WakeWord.followUp(text);
            if (order.isEmpty()) {
                events.notice("Lumen heard nothing after its name.");
            } else {
                events.order(order);
            }
            return;
        }
        Optional<String> order = WakeWord.order(text);
        if (order.isEmpty()) {
            falseWake(now);
            return;
        }
        wakes++;
        if (order.get().isEmpty()) {
            followUpUntil = now + FOLLOW_UP_MILLIS;
            if (next != null && nextStartedAt < followUpUntil) {
                // "Lumen … raise shields": the order was said while the name was checked; it is not asked for.
                followUpUntil = Long.MIN_VALUE;
                followUp(next);
            } else if (!detector.inUtterance()) {
                events.awaiting();
            }
            // Otherwise the player is already saying it, and the window takes it when they finish.
        } else {
            events.order(order.get());
        }
    }

    private void falseWake(long now) {
        falseWakes++;
        falseWakeTimes.addLast(now);
        while (!falseWakeTimes.isEmpty() && now - falseWakeTimes.peekFirst() > FALSE_WAKE_WINDOW_MILLIS) {
            falseWakeTimes.removeFirst();
        }
        if (falseWakeTimes.size() >= FALSE_WAKE_LIMIT) {
            falseWakeTimes.clear();
            cooldownUntil = now + COOLDOWN_MILLIS;
            events.notice("The wake word woke " + FALSE_WAKE_LIMIT + " times in a minute for something that was not \""
                    + WakeWord.WORD + "\"; it rests for " + COOLDOWN_MILLIS / 1000 + " s. Push-to-talk still works.");
        }
    }

    /** Lumen is speaking: drop the utterance under way, and its spotting, but not a whole one being transcribed. */
    private void mute() {
        detector.reset();
        decided = false;
        owned = null;
        followUpUtterance = false;
        if (job != null && job.whole == null) {
            job.cancel.cancel();
            job = null;
        }
    }

    /** Stops listening: called under the lock, the caller then stops the capture outside it. */
    private void halt() {
        running = false;
        generation++;
        discard();
    }

    private void discard() {
        if (job != null) {
            job.cancel.cancel();
            job = null;
        }
        detector.reset();
        decided = false;
        owned = null;
        followUpUtterance = false;
        followUpUntil = Long.MIN_VALUE;
        held = null;
    }

    /**
     * Stops trying until {@value #RETRY_MILLIS} ms from now, and reports the first failure of a run of them.
     *
     * @param now the clock
     * @param reason a few words for the status line
     * @param problem what the player is told
     */
    private void fail(long now, String reason, VoiceProblem problem) {
        lastFailure = reason;
        retryAt = now + RETRY_MILLIS;
        if (!failureReported) {
            failureReported = true;
            events.problem(problem);
        }
    }

    private static String retrying() {
        return "The wake word tries again every " + RETRY_MILLIS / 1000 + " s; push-to-talk and typing still work.";
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
