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
 * loud frame, so an utterance whose speech ends before the head never sends one. {@link Event.Ended}
 * is sent when the utterance ends or reaches {@link Config#maxFrames()}. An utterance with fewer than
 * {@link Config#minLoudFrames()} loud frames (a click, a key) ends with no event at all.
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
     */
    public record Config(double minLevel, double overFloor, int startFrames, int endFrames, int preRollFrames,
            int tailFrames, int minLoudFrames, int headFrames, int maxFrames) {

        /**
         * About -42 dBFS and +9.5 dB over the floor; 60 ms to start, 700 ms of quiet to end, 300 ms kept before and
         * after, 200 ms of sound at least, the head at 1.8 s, and a cut at 10 s.
         */
        public static final Config DEFAULTS = new Config(0.008, 3.0, 3, 35, 15, 15, 10, 90, 500);

        public Config {
            if (!(minLevel > 0 && minLevel < 1) || !(overFloor >= 1)) {
                throw new IllegalArgumentException("a gate needs a level in (0, 1) and a ratio of at least 1");
            }
            if (startFrames < 1 || endFrames < 1 || preRollFrames < 0 || tailFrames < 0 || tailFrames > endFrames
                    || minLoudFrames < 1 || headFrames < 1 || maxFrames < headFrames) {
                throw new IllegalArgumentException("frame counts out of order");
            }
        }
    }

    /** What an utterance produced. */
    public sealed interface Event {

        /**
         * The first {@link Config#headFrames()} of an utterance still going on.
         *
         * @param audio its audio
         */
        record Head(Pcm audio) implements Event {
        }

        /**
         * A whole utterance.
         *
         * @param audio its audio, pre-roll and tail included
         * @param cut whether it reached {@link Config#maxFrames()} rather than falling quiet
         * @param headSent whether its {@link Head} was sent
         */
        record Ended(Pcm audio, boolean cut, boolean headSent) implements Event {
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
    private boolean speaking;
    private boolean headSent;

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
        boolean loud = level >= config.minLevel() && level >= floor * config.overFloor();
        // Down fast to a quieter room; up slowly, and slower still while it is loud, so speech does not raise the
        // floor over itself but a fan that never stops does, in the end.
        if (level < floor) {
            floor += (level - floor) * 0.3;
        } else {
            floor += (level - floor) * (loud ? 0.001 : 0.02);
        }
        if (!speaking) {
            preRoll.addLast(frame);
            while (preRoll.size() > config.preRollFrames() + config.startFrames()) {
                preRoll.removeFirst();
            }
            loudRun = loud ? loudRun + 1 : 0;
            if (loudRun >= config.startFrames()) {
                speaking = true;
                utterance.addAll(preRoll);
                preRoll.clear();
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
        // Only while the player is still making sound: an utterance that has fallen quiet ends soon and is sent whole,
        // so its head would only start the spotter on a clip the end makes anyway.
        if (!headSent && quietRun == 0 && utterance.size() >= config.headFrames()
                && loudFrames >= config.minLoudFrames()) {
            headSent = true;
            events.add(new Event.Head(join(config.headFrames())));
        }
    }

    private void finish(List<Event> events, boolean cut) {
        if (loudFrames >= config.minLoudFrames()) {
            int keep = cut ? utterance.size() : Math.min(utterance.size(), lastLoudFrame + config.tailFrames());
            events.add(new Event.Ended(join(keep), cut, headSent));
        }
        utterance.clear();
        speaking = false;
        loudRun = 0;
        quietRun = 0;
        loudFrames = 0;
        headSent = false;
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
