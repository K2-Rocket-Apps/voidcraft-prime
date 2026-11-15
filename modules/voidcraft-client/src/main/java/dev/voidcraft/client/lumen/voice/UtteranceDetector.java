package dev.voidcraft.client.lumen.voice;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Cuts a continuous 16 kHz microphone stream into utterances by loudness, so that the wake word's keyword spotter
 * only runs when somebody has said something (Issue #522, ADR-0139). It is an energy gate, not a speech model: it does
 * not know speech from a door, and need not. The spotter and the transcript check decide what was said; this only
 * keeps them from running on silence.
 *
 * <p><b>How.</b> The stream is read in {@value #FRAME_MILLIS} ms frames. A frame is loud when its RMS is above both
 * {@link Config#minLevel()} and {@link Config#overFloor()} times the noise floor, a running estimate that falls quickly
 * to a quieter room and rises slowly to a louder one. {@link Config#startFrames()} loud frames in a row start an
 * utterance, which keeps the {@link Config#preRollFrames()} frames before them so a word's soft start is not lost.
 * {@link Config#endFrames()} quiet frames in a row end it, so the comma pause in "Lumen, raise shields" does not.
 *
 * <p><b>Events.</b> {@link Event.Head} is sent once, when an utterance first reaches {@link Config#headFrames()}: the
 * wake word comes first, so the spotter can start on the head while the player is still talking. It is sent only on a
 * loud frame, so an utterance whose speech ends before the head never sends one that way. Such an utterance sends
 * what it has as its head instead, after {@link Config#earlyQuietFrames()} quiet frames, well before the
 * {@link Config#endFrames()} that end it (Issue #526): "Lumen" said alone is then being spotted while the gate still
 * waits to be sure the player has stopped, which brings the chime about 400 ms sooner; if they go on ("Lumen, raise
 * shields" with a pause at the comma), the utterance simply continues. {@link Event.Ended} is sent when the utterance
 * ends or reaches {@link Config#maxFrames()}. An utterance with fewer than {@link Config#minLoudFrames()} loud frames
 * (a click, a key) ends with no event at all.
 *
 * <p><b>Gates</b> (Issue #526). While Lumen's activation chime sounds, the stream is read through
 * {@link Gate#VOICE_BAND}: a frame is loud only by the part of it below about 1 kHz, where a voice is and the chime (E6
 * and B6, 1.3 kHz and up) is not, so a player who starts the order during the chime is heard from their first word
 * while the chime's own echo starts nothing. While Lumen speaks, its acknowledgement included, the stream is read
 * through {@link Gate#CLOSED}: nothing can start, since a voice cannot be told from Lumen's own echo, but the stream
 * is still watched, and an utterance that starts less than {@link Config#endFrames()} quiet frames after a loud frame
 * heard through the closed gate is marked {@code overCue}: had the gate been open, that sound and this would have been
 * one utterance, whose start was not heard, so it must not be taken as an order as it stands. In both, the noise floor
 * is left as it was.
 *
 * <p>Not thread-safe: one capture thread feeds it.
 */
public final class UtteranceDetector {

    /** The rate it reads. */
    public static final int SAMPLE_RATE = MicrophoneCapture.TARGET_RATE;

    /** One frame's length. */
    public static final int FRAME_MILLIS = 20;

    /** One frame's samples. */
    public static final int FRAME_SAMPLES = SAMPLE_RATE * FRAME_MILLIS / 1000;

    /**
     * The gate's tuning, in frames of {@value #FRAME_MILLIS} ms.
     *
     * @param minLevel the RMS (0 to 1) below which nothing is loud, however quiet the room
     * @param overFloor how many times the noise floor's RMS a loud frame is
     * @param startFrames loud frames in a row that start an utterance
     * @param endFrames quiet frames in a row that end one
     * @param preRollFrames frames kept from before the start
     * @param tailFrames quiet frames kept after the last loud one
     * @param minLoudFrames the fewest loud frames an utterance needs to be reported
     * @param headFrames the length at which the head is reported
     * @param maxFrames the length at which an utterance is cut
     * @param earlyQuietFrames quiet frames after which an utterance that has not reported its head reports what it
     *     has so far as its head, 0 for never; fewer than {@code endFrames}
     */
    public record Config(double minLevel, double overFloor, int startFrames, int endFrames, int preRollFrames,
            int tailFrames, int minLoudFrames, int headFrames, int maxFrames, int earlyQuietFrames) {

        /**
         * About -42 dBFS and +9.5 dB over the floor; 60 ms to start, 700 ms of quiet to end, 300 ms kept before and
         * after, 200 ms of sound at least, the head at 1.8 s, or after 300 ms of quiet for a shorter utterance, and a
         * cut at 10 s.
         */
        public static final Config DEFAULTS = new Config(0.008, 3.0, 3, 35, 15, 15, 10, 90, 500, 15);

        public Config {
            if (!(minLevel > 0 && minLevel < 1) || !(overFloor >= 1)) {
                throw new IllegalArgumentException("a gate needs a level in (0, 1) and a ratio of at least 1");
            }
            if (startFrames < 1 || endFrames < 1 || preRollFrames < 0 || tailFrames < 0 || tailFrames > endFrames
                    || minLoudFrames < 1 || headFrames < 1 || maxFrames < headFrames || earlyQuietFrames < 0
                    || earlyQuietFrames >= endFrames) {
                throw new IllegalArgumentException("frame counts out of order");
            }
        }

        /** A gate that never reports a head early, as before Issue #526. */
        public Config(double minLevel, double overFloor, int startFrames, int endFrames, int preRollFrames,
                int tailFrames, int minLoudFrames, int headFrames, int maxFrames) {
            this(minLevel, overFloor, startFrames, endFrames, preRollFrames, tailFrames, minLoudFrames, headFrames,
                    maxFrames, 0);
        }
    }

    /** How the gate hears a stretch of the stream. */
    public enum Gate {
        /** As it is. */
        OPEN,
        /**
         * By the voice band alone, below about 1 kHz (two moving averages, of 12 and 8 samples, which take the chime's
         * notes down by more than 40 dB and a voice's first formant by under 5): the chime starts nothing, a voice
         * starts and carries an utterance as it would.
         */
        VOICE_BAND,
        /**
         * Watched but not heard: nothing starts. An utterance already under way is heard to its end, and one that
         * starts after the gate opens again, with less than the quiet that ends an utterance since a loud frame heard
         * through it, is marked as begun over it.
         */
        CLOSED
    }

    /** What an utterance produced. */
    public sealed interface Event {

        /**
         * The first {@link Config#headFrames()} of an utterance still going on, or all so far of one that has gone
         * quiet for {@link Config#earlyQuietFrames()} without sending its head, and may yet go on.
         *
         * @param audio its audio
         * @param early whether it was sent at a pause rather than at {@link Config#headFrames()}: what comes after
         *     the pause, if the utterance goes on, is not in it
         * @param sinceStartMillis how long ago its first loud frame was, as the stream counts it
         * @param overCue whether sound heard through a {@link Gate#CLOSED} gate ran into it, so its start was not heard
         */
        record Head(Pcm audio, boolean early, long sinceStartMillis, boolean overCue) implements Event {
        }

        /**
         * A whole utterance.
         *
         * @param audio its audio, pre-roll and tail included
         * @param cut whether it reached {@link Config#maxFrames()} rather than falling quiet
         * @param headSent whether its {@link Head} was sent
         * @param sinceStartMillis how long ago its first loud frame was: the audio's own length is no guide, since it
         *     holds the pre-roll from before the start and leaves out the quiet that ended it
         * @param overCue whether sound heard through a {@link Gate#CLOSED} gate ran into it, so its start was not heard
         */
        record Ended(Pcm audio, boolean cut, boolean headSent, long sinceStartMillis, boolean overCue)
                implements Event {
        }
    }

    private final Config config;
    private final short[] partial = new short[FRAME_SAMPLES];
    private int partialLength;
    private final ArrayDeque<short[]> preRoll = new ArrayDeque<>();
    private final List<short[]> utterance = new ArrayList<>();
    private double floor;
    private int loudRun;
    private int quietRun;
    private int loudFrames;
    private int lastLoudFrame;
    /** The utterance's first loud frame, by its index in {@link #utterance}. */
    private int speechStart;
    private boolean speaking;
    private boolean headSent;
    /** Whether the utterance under way began over a closed gate. */
    private boolean overCue;
    /** Frames since the last loud frame heard through a closed gate, up to {@link #NEVER}. */
    private int sinceClosedLoud = NEVER;
    private Gate gate = Gate.OPEN;
    /** The last samples before this frame, for the voice-band filter's two moving averages. */
    private final short[] bandHistory = new short[BAND_HISTORY];

    /** No loud frame through a closed gate since the last reset. */
    private static final int NEVER = Integer.MAX_VALUE / 2;

    /** The voice-band filter's two moving averages, in samples. */
    private static final int BAND_FIRST = 12;
    private static final int BAND_SECOND = 8;
    private static final int BAND_HISTORY = BAND_FIRST + BAND_SECOND - 2;

    /** A detector with {@link Config#DEFAULTS}. */
    public UtteranceDetector() {
        this(Config.DEFAULTS);
    }

    /**
     * @param config its tuning
     */
    public UtteranceDetector(Config config) {
        this.config = config;
        this.floor = config.minLevel() / config.overFloor();
    }

    /**
     * Reads more of the stream.
     *
     * @param samples the next samples at {@value #SAMPLE_RATE} Hz, any number
     * @return what they completed, in order; usually nothing
     */
    public List<Event> accept(short[] samples) {
        return accept(samples, Gate.OPEN);
    }

    /**
     * Reads more of the stream through a gate.
     *
     * @param samples the next samples at {@value #SAMPLE_RATE} Hz, any number
     * @param through how they are heard
     * @return what they completed, in order; usually nothing
     */
    public List<Event> accept(short[] samples, Gate through) {
        this.gate = java.util.Objects.requireNonNull(through, "through");
        List<Event> events = new ArrayList<>(1);
        int at = 0;
        while (at < samples.length) {
            int take = Math.min(FRAME_SAMPLES - partialLength, samples.length - at);
            System.arraycopy(samples, at, partial, partialLength, take);
            partialLength += take;
            at += take;
            if (partialLength == FRAME_SAMPLES) {
                frame(partial.clone(), events);
                partialLength = 0;
            }
        }
        return events;
    }

    /** Forgets everything heard: Lumen started speaking, or the stream stopped. The noise floor is kept. */
    public void reset() {
        partialLength = 0;
        preRoll.clear();
        utterance.clear();
        loudRun = 0;
        quietRun = 0;
        loudFrames = 0;
        speaking = false;
        headSent = false;
        overCue = false;
        sinceClosedLoud = NEVER;
    }

    /** @return whether an utterance is under way */
    public boolean inUtterance() {
        return speaking;
    }

    /** @return the noise floor's RMS, 0 to 1 */
    public double noiseFloor() {
        return floor;
    }

    private void frame(short[] frame, List<Event> events) {
        double level = Pcm.rms(frame, 0, frame.length);
        double band = voiceBandRms(frame);
        double heard = gate == Gate.VOICE_BAND ? band : level;
        boolean loud = heard >= config.minLevel() && heard >= floor * config.overFloor();
        // Down fast to a quieter room; up slowly, and slower still while it is loud, so speech does not raise the
        // floor over itself but a fan that never stops does, in the end. Not while a cue sounds: it is not the room.
        if (gate == Gate.OPEN) {
            if (level < floor) {
                floor += (level - floor) * 0.3;
            } else {
                floor += (level - floor) * (loud ? 0.001 : 0.02);
            }
        }
        if (!speaking) {
            preRoll.addLast(frame);
            while (preRoll.size() > config.preRollFrames() + config.startFrames()) {
                preRoll.removeFirst();
            }
            loudRun = loud ? loudRun + 1 : 0;
            sinceClosedLoud = gate == Gate.CLOSED && loud ? 0 : Math.min(NEVER, sinceClosedLoud + 1);
            if (gate == Gate.CLOSED) {
                return;
            }
            if (loudRun >= config.startFrames()) {
                speaking = true;
                // The quiet between the sound under the gate and this run would not have ended an utterance: the
                // two are one, and this one's start was not heard.
                overCue = sinceClosedLoud - loudRun < config.endFrames();
                sinceClosedLoud = NEVER;
                utterance.addAll(preRoll);
                preRoll.clear();
                speechStart = utterance.size() - loudRun;
                loudFrames = loudRun;
                lastLoudFrame = utterance.size();
                quietRun = 0;
                headSent = false;
                headIfDue(events);
            }
            return;
        }
        utterance.add(frame);
        if (loud) {
            loudFrames++;
            quietRun = 0;
            lastLoudFrame = utterance.size();
        } else {
            quietRun++;
        }
        headIfDue(events);
        if (utterance.size() >= config.maxFrames()) {
            finish(events, true);
        } else if (quietRun >= config.endFrames()) {
            finish(events, false);
        }
    }

    private void headIfDue(List<Event> events) {
        if (headSent || loudFrames < config.minLoudFrames()) {
            return;
        }
        // While the player is still making sound, a long utterance's head is its first headFrames.
        if (quietRun == 0 && utterance.size() >= config.headFrames()) {
            headSent = true;
            events.add(new Event.Head(join(config.headFrames()), false, sinceStartMillis(), overCue));
            return;
        }
        // One that has gone quiet without a head (it was shorter, or quiet just as it reached the head's length) is
        // sent as it is, early: the end would only make the same clip later.
        if (config.earlyQuietFrames() > 0 && quietRun == config.earlyQuietFrames()) {
            headSent = true;
            events.add(new Event.Head(join(Math.min(utterance.size(), lastLoudFrame + config.tailFrames())), true,
                    sinceStartMillis(), overCue));
        }
    }

    private long sinceStartMillis() {
        return (long) (utterance.size() - speechStart) * FRAME_MILLIS;
    }

    private void finish(List<Event> events, boolean cut) {
        if (loudFrames >= config.minLoudFrames()) {
            int keep = cut ? utterance.size() : Math.min(utterance.size(), lastLoudFrame + config.tailFrames());
            events.add(new Event.Ended(join(keep), cut, headSent, sinceStartMillis(), overCue));
        }
        utterance.clear();
        speaking = false;
        loudRun = 0;
        quietRun = 0;
        loudFrames = 0;
        headSent = false;
        overCue = false;
    }

    /**
     * A frame's level in the voice band: the RMS of the frame after two moving averages, of {@value #BAND_FIRST} and
     * {@value #BAND_SECOND} samples, which together pass a voice's fundamental and first formant (200 Hz loses 0.5 dB,
     * 600 Hz 4.4 dB, 1 kHz 14 dB) and all but remove the chime's notes (E6, 1318.5 Hz: -46 dB; B6, 1975.5 Hz:
     * -51 dB). Run on every frame, so its history is always the samples just before.
     */
    private double voiceBandRms(short[] frame) {
        int n = frame.length;
        double[] x = new double[BAND_HISTORY + n];
        for (int i = 0; i < BAND_HISTORY; i++) {
            x[i] = bandHistory[i];
        }
        for (int i = 0; i < n; i++) {
            x[BAND_HISTORY + i] = frame[i];
        }
        double[] first = new double[BAND_SECOND - 1 + n];
        for (int i = 0; i < first.length; i++) {
            double sum = 0;
            for (int k = 0; k < BAND_FIRST; k++) {
                sum += x[i + k];
            }
            first[i] = sum / BAND_FIRST;
        }
        double squares = 0;
        for (int i = 0; i < n; i++) {
            double sum = 0;
            for (int k = 0; k < BAND_SECOND; k++) {
                sum += first[i + k];
            }
            double y = sum / BAND_SECOND / Short.MAX_VALUE;
            squares += y * y;
        }
        System.arraycopy(frame, n - BAND_HISTORY, bandHistory, 0, BAND_HISTORY);
        return Math.sqrt(squares / n);
    }

    private Pcm join(int frames) {
        short[] out = new short[frames * FRAME_SAMPLES];
        for (int i = 0; i < frames; i++) {
            System.arraycopy(utterance.get(i), 0, out, i * FRAME_SAMPLES, FRAME_SAMPLES);
        }
        return Pcm.wrap(SAMPLE_RATE, out);
    }

    @Override
    public String toString() {
        return "UtteranceDetector[" + (speaking ? "speaking, " + utterance.size() + " frames" : "quiet")
                + ", floor " + String.format(java.util.Locale.ROOT, "%.4f", floor) + "]";
    }
}
