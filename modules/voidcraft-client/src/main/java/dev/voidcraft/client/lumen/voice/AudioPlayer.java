package dev.voidcraft.client.lumen.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;

/**
 * Plays Lumen's spoken sentences on a Java Sound output line, one after another without a gap, at the player's volume
 * (ADR-0136 D11).
 *
 * <p>Clips are queued and written by one worker thread, which keeps its line open from one clip to the next so the
 * sentences of a reply run together, and closes it after {@value #IDLE_MILLIS} ms with nothing to play so the device
 * is not held while Lumen is quiet. {@link #stop()} is immediate: it stops and flushes the line under the worker, so
 * the sound ends within one write of about {@value #CHUNK_MILLIS} ms, and every queued clip is finished
 * {@link Outcome#STOPPED}.
 *
 * <p>Volume is applied by scaling the samples, clamped to 16 bits, rather than through a line's gain control, which
 * many lines do not offer and whose units differ between those that do.
 *
 * <p>A machine with no output device is an ordinary machine: a clip that cannot be played finishes
 * {@link Outcome#UNAVAILABLE}, {@link #availability()} says why, and nothing is thrown, a {@link LinkageError} from a
 * Java runtime without its sound library included.
 *
 * <p>A {@link Tap} can be given every clip as it starts playing, at the volume it is played at: the developer seam
 * {@code -Dvoidcraft.lumen.dev.speakerTee} ({@link DevAudio}) writes each one to a WAV file with it.
 */
public final class AudioPlayer implements AutoCloseable {

    /** How a clip ended. */
    public enum Outcome {
        /** It was played to its end. */
        PLAYED,
        /** It was stopped, or dropped from the queue, before its end. */
        STOPPED,
        /** No output line could be opened or kept for it. */
        UNAVAILABLE
    }

    /** An open output line: the part of a {@link SourceDataLine} this class uses. */
    public interface PlaybackLine {

        /** Starts playing what is written. */
        void start();

        /**
         * Writes frames, blocking while the line's buffer is full, until they are written or the line is stopped.
         *
         * @param buffer the frames
         * @param offset from where
         * @param length how many bytes, a whole number of frames
         * @return how many bytes were written
         */
        int write(byte[] buffer, int offset, int length);

        /** Blocks until everything written has been played, or the line is stopped. */
        void drain();

        /** Stops playing; a blocked write or drain returns. */
        void stop();

        /** Discards what is written but not yet played. */
        void flush();

        /** Releases the device. */
        void close();
    }

    /** Opens output lines. */
    @FunctionalInterface
    public interface LineFactory {

        /**
         * Opens a line in exactly this format.
         *
         * @param format 16-bit signed little-endian mono PCM
         * @return the open, not yet started, line
         * @throws LineUnavailableException when no line in that format can be opened
         */
        PlaybackLine open(AudioFormat format) throws LineUnavailableException;
    }

    /** Is given every clip as it starts playing. */
    @FunctionalInterface
    public interface Tap {

        /**
         * Called on the playback thread as the clip's first samples go to the line; it must return quickly.
         *
         * @param label what the clip is, such as {@code chime} or {@code speech-3-0}
         * @param played the clip at the volume it is played at
         */
        void played(String label, Pcm played);
    }

    /**
     * One queued clip.
     *
     * @param started completes as the clip's first samples are handed to the line, which holds at most a fifth of a
     *     second ahead of what is heard; cancelled if it never starts
     * @param finished completes once with how it ended
     */
    public record Playback(CompletableFuture<Void> started, CompletableFuture<Outcome> finished) {
    }

    /** How long a write is, and so the longest a stop waits for the worker to notice. */
    public static final int CHUNK_MILLIS = 20;

    /** How long the line stays open with nothing to play. */
    public static final long IDLE_MILLIS = 2_000;

    /** How long a line may accept nothing before it is given up as broken. */
    private static final long STALLED_MILLIS = 2_000;

    private final LineFactory factory;
    private final ThreadFactory threads;
    private final LinkedBlockingQueue<Item> queue = new LinkedBlockingQueue<>();
    private final Object lock = new Object();
    private volatile long generation;
    private PlaybackLine writing;
    private Thread worker;
    private boolean closed;
    private volatile AudioAvailability availability = AudioAvailability.ready();
    private volatile Tap tap;

    /**
     * A player whose worker is a daemon thread.
     *
     * @param factory where lines come from
     */
    public AudioPlayer(LineFactory factory) {
        this(factory, runnable -> {
            Thread thread = new Thread(runnable, "voidcraft-lumen-speaker");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * @param factory where lines come from
     * @param threads makes the worker thread
     */
    public AudioPlayer(LineFactory factory, ThreadFactory threads) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.threads = Objects.requireNonNull(threads, "threads");
    }

    /**
     * Java Sound's output lines, from the default device or the one the player chose.
     *
     * @param mixerName the {@link Mixer.Info#getName() name} of the device, or null or blank for the system default
     * @return the factory
     */
    public static LineFactory systemLines(String mixerName) {
        return format -> {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            SourceDataLine line = (SourceDataLine) (mixerName == null || mixerName.isBlank() ? AudioSystem.getLine(info)
                    : mixer(mixerName).getLine(info));
            // A fifth of a second of buffer rides out a game frame's hitch without holding the sound far behind.
            line.open(format, Math.max(format.getFrameSize(), (int) (format.getFrameRate() / 5)
                    * format.getFrameSize()));
            return new PlaybackLine() {
                @Override
                public void start() {
                    line.start();
                }

                @Override
                public int write(byte[] buffer, int offset, int length) {
                    return line.write(buffer, offset, length);
                }

                @Override
                public void drain() {
                    line.drain();
                }

                @Override
                public void stop() {
                    line.stop();
                }

                @Override
                public void flush() {
                    line.flush();
                }

                @Override
                public void close() {
                    line.close();
                }
            };
        };
    }

    private static Mixer mixer(String name) throws LineUnavailableException {
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            if (info.getName().equals(name)) {
                return AudioSystem.getMixer(info);
            }
        }
        throw new LineUnavailableException("no sound device is named '" + name + "'");
    }

    /**
     * Gives every clip, as it starts playing, to a tap as well as to the line.
     *
     * @param next the tap, or null for none
     */
    public void tap(Tap next) {
        this.tap = next;
    }

    /**
     * Queues a clip behind whatever is playing.
     *
     * @param pcm the clip
     * @param volume 0 to 1
     * @return its progress
     */
    public Playback play(Pcm pcm, double volume) {
        return play(pcm, volume, "clip");
    }

    /**
     * Queues a clip behind whatever is playing.
     *
     * @param pcm the clip
     * @param volume 0 to 1
     * @param label what it is, for a {@link Tap}
     * @return its progress
     */
    public Playback play(Pcm pcm, double volume, String label) {
        Objects.requireNonNull(pcm, "pcm");
        Objects.requireNonNull(label, "label");
        if (!Double.isFinite(volume) || volume < 0.0 || volume > 1.0) {
            throw new IllegalArgumentException("volume " + volume + " is outside 0 to 1");
        }
        short[] scaled = scale(pcm.array(), volume);
        Item item = new Item(pcm.sampleRate(), littleEndian(scaled), label, tap == null ? null : scaled);
        synchronized (lock) {
            if (closed) {
                item.finish(Outcome.STOPPED);
                return item.playback;
            }
            item.generation = generation;
            queue.add(item);
            if (worker == null) {
                worker = threads.newThread(this::work);
                worker.start();
            }
        }
        return item.playback;
    }

    /** Stops what is playing at once and drops everything queued. */
    public void stop() {
        List<Item> dropped = new ArrayList<>();
        PlaybackLine line;
        synchronized (lock) {
            generation++;
            queue.drainTo(dropped);
            line = writing;
        }
        if (line != null) {
            try {
                line.stop();
                line.flush();
            } catch (RuntimeException ignored) {
                // The worker sees the new generation within one write and closes the line itself.
            }
        }
        for (Item item : dropped) {
            item.finish(Outcome.STOPPED);
        }
    }

    /**
     * Opens and closes a line, for a settings screen to say whether speech can be heard. Call it while nothing is
     * playing: a device that allows one line at a time would refuse it.
     *
     * @param sampleRate the rate to try, such as Kokoro's 24 kHz
     * @return ready, or unavailable with the reason
     */
    public AudioAvailability probe(int sampleRate) {
        try {
            closeQuietly(factory.open(format(sampleRate)));
            availability = AudioAvailability.ready();
        } catch (LineUnavailableException | RuntimeException | LinkageError e) {
            availability = unavailable(sampleRate, e);
        }
        return availability;
    }

    /** @return whether the last line opened, and if not, why */
    public AudioAvailability availability() {
        return availability;
    }

    /** Stops everything and lets the worker end; later clips finish {@link Outcome#STOPPED} at once. */
    @Override
    public void close() {
        Thread running;
        synchronized (lock) {
            closed = true;
            running = worker;
        }
        stop();
        if (running != null) {
            running.interrupt();
        }
    }

    private void work() {
        PlaybackLine line = null;
        int lineRate = -1;
        try {
            while (true) {
                Item item;
                try {
                    item = queue.poll(IDLE_MILLIS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    return;
                }
                if (item == null) {
                    synchronized (lock) {
                        if (queue.isEmpty()) {
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                if (stale(item)) {
                    item.finish(Outcome.STOPPED);
                    continue;
                }
                if (line == null || lineRate != item.rate) {
                    closeQuietly(line);
                    line = null;
                    try {
                        PlaybackLine opened = factory.open(format(item.rate));
                        opened.start();
                        line = opened;
                        lineRate = item.rate;
                        availability = AudioAvailability.ready();
                    } catch (LineUnavailableException | RuntimeException | LinkageError e) {
                        availability = unavailable(item.rate, e);
                        item.finish(Outcome.UNAVAILABLE);
                        continue;
                    }
                }
                Outcome outcome = play(line, item);
                if (outcome != Outcome.PLAYED) {
                    closeQuietly(line);
                    line = null;
                }
                item.finish(outcome);
            }
        } finally {
            closeQuietly(line);
            synchronized (lock) {
                if (worker == Thread.currentThread()) {
                    worker = null;
                }
            }
        }
    }

    /** Writes one clip; the last in the queue is drained, so it finishes when it has been heard. */
    private Outcome play(PlaybackLine line, Item item) {
        synchronized (lock) {
            if (stale(item)) {
                return Outcome.STOPPED;
            }
            writing = line;
        }
        try {
            item.playback.started.complete(null);
            Tap listening = tap;
            if (listening != null && item.scaled != null) {
                try {
                    listening.played(item.label, Pcm.wrap(item.rate, item.scaled));
                } catch (RuntimeException ignored) {
                    // A developer's tap that fails must not stop the clip being heard.
                }
            }
            int chunk = item.rate * 2 * CHUNK_MILLIS / 1000;
            long stalledSince = -1;
            for (int offset = 0; offset < item.bytes.length; ) {
                if (stale(item) || Thread.currentThread().isInterrupted()) {
                    return Outcome.STOPPED;
                }
                int written = line.write(item.bytes, offset, Math.min(chunk, item.bytes.length - offset));
                if (written > 0) {
                    offset += written;
                    stalledSince = -1;
                    continue;
                }
                long now = System.nanoTime();
                if (stalledSince < 0) {
                    stalledSince = now;
                } else if (now - stalledSince > STALLED_MILLIS * 1_000_000L) {
                    availability = AudioAvailability.unavailable("the sound device stopped accepting audio");
                    return Outcome.UNAVAILABLE;
                }
                sleepBriefly();
            }
            if (queue.isEmpty()) {
                line.drain();
            }
            return stale(item) ? Outcome.STOPPED : Outcome.PLAYED;
        } catch (RuntimeException e) {
            if (stale(item)) {
                return Outcome.STOPPED;
            }
            availability = AudioAvailability.unavailable("the sound device failed: " + message(e));
            return Outcome.UNAVAILABLE;
        } finally {
            synchronized (lock) {
                writing = null;
            }
        }
    }

    private boolean stale(Item item) {
        return item.generation != generation;
    }

    /**
     * Scales samples by a gain, rounding and clamping to 16 bits.
     *
     * @param samples the samples
     * @param gain 0 or more; 1 leaves them as they are
     * @return new samples
     */
    static short[] scale(short[] samples, double gain) {
        if (!Double.isFinite(gain) || gain < 0.0) {
            throw new IllegalArgumentException("gain " + gain + " is not a finite, non-negative number");
        }
        short[] out = new short[samples.length];
        for (int i = 0; i < samples.length; i++) {
            long value = Math.round(samples[i] * gain);
            out[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
        }
        return out;
    }

    static byte[] littleEndian(short[] samples) {
        byte[] out = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            out[2 * i] = (byte) samples[i];
            out[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return out;
    }

    static AudioFormat format(int sampleRate) {
        return new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, sampleRate, 16, 1, 2, sampleRate, false);
    }

    private static AudioAvailability unavailable(int sampleRate, Throwable error) {
        return AudioAvailability.unavailable("no speaker opened at " + sampleRate + " Hz mono: " + message(error));
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : " (" + message + ")");
    }

    private static void sleepBriefly() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(PlaybackLine line) {
        if (line == null) {
            return;
        }
        try {
            line.close();
        } catch (RuntimeException ignored) {
            // A device that will not close is released by the system when the game exits; nothing else can be done.
        }
    }

    /** One clip in the queue. */
    private static final class Item {

        final int rate;
        final byte[] bytes;
        final String label;
        /** The samples played, kept only while a tap is set. */
        final short[] scaled;
        final Playback playback = new Playback(new CompletableFuture<>(), new CompletableFuture<>());
        long generation;

        Item(int rate, byte[] bytes, String label, short[] scaled) {
            this.rate = rate;
            this.bytes = bytes;
            this.label = label;
            this.scaled = scaled;
        }

        void finish(Outcome outcome) {
            playback.started.cancel(false);
            playback.finished.complete(outcome);
        }
    }
}
