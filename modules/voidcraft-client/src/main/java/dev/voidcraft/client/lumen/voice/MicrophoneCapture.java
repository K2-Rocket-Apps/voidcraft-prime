package dev.voidcraft.client.lumen.voice;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadFactory;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;

/**
 * Records the player's push-to-talk speech from a Java Sound capture line, only while the key is held, and hands it
 * over at 16 kHz mono, the rate the recognizer reads (ADR-0136 D11).
 *
 * <p>16 kHz mono is asked for first. Many devices, and Windows' shared-mode mixers in particular, open only at the
 * rates they run at, so 44.1 and 48 kHz are tried next, then the same three in stereo for a device that has no mono
 * mode at all; the result is mixed to mono and {@linkplain Resampler resampled}. A recording stops itself at
 * {@value #MAX_MILLIS} ms, the most a held key is honoured: the recognizer and Gemma's audio input are both built
 * for clips of about that length.
 *
 * <p>No microphone, a line another program holds, a missing sound library: each is reported by {@link #start()} as
 * {@link AudioAvailability#unavailable} with the reason, never thrown, because Lumen's text must work the same on a
 * machine that cannot record. That includes a {@link LinkageError}, which is how a Java runtime without its Java
 * Sound native library answers the first touch of {@link AudioSystem}.
 *
 * <p><b>Continuous capture.</b> The wake word (Issue #522, ADR-0138) listens with {@link #stream(FrameSink)}: the same
 * line and formats, but every read is handed at once, as {@value #TARGET_RATE} Hz mono, to a sink rather than kept,
 * and there is no length limit. Nothing is kept here; the sink decides what is worth holding. A device that fails
 * mid-stream ends the stream, which {@link #capturing()} then reports.
 *
 * <p>The line sits behind {@link LineFactory} so tests feed it recorded audio; {@link #systemLines(String)} is the
 * real one.
 */
public final class MicrophoneCapture {

    /** The rate every recording is handed over at. */
    public static final int TARGET_RATE = 16_000;

    /** The longest recording; capture stops itself here. */
    public static final long MAX_MILLIS = 30_000;

    private static final int[] RATES = {16_000, 44_100, 48_000};
    private static final int[] CHANNELS = {1, 2};
    private static final long JOIN_MILLIS = 2_000;

    /** An open capture line: the part of a {@link TargetDataLine} this class uses. */
    public interface CaptureLine {

        /** Starts delivering audio. */
        void start();

        /**
         * Reads whole frames, blocking until some arrive or the line is stopped.
         *
         * @param buffer where to put them
         * @param offset from where
         * @param length at most this many bytes, a whole number of frames
         * @return how many bytes were read
         */
        int read(byte[] buffer, int offset, int length);

        /** @return bytes ready to read without blocking */
        int available();

        /** Stops delivering audio; a blocked read returns. */
        void stop();

        /** Releases the device. */
        void close();
    }

    /** Receives a continuous capture's audio, on the capture's own thread. */
    @FunctionalInterface
    public interface FrameSink {

        /**
         * @param samples the next stretch of audio, {@value MicrophoneCapture#TARGET_RATE} Hz mono, the sink's own to
         *     keep
         */
        void frames(short[] samples);
    }

    /** Opens capture lines. */
    @FunctionalInterface
    public interface LineFactory {

        /**
         * Opens a line in exactly this format.
         *
         * @param format 16-bit signed little-endian PCM at one rate and channel count
         * @return the open, not yet started, line
         * @throws LineUnavailableException when no line in that format can be opened
         */
        CaptureLine open(AudioFormat format) throws LineUnavailableException;
    }

    private final LineFactory factory;
    private final ThreadFactory threads;
    private Session session;
    private volatile double level;
    private volatile boolean limitReached;

    /**
     * A capture whose reader is a daemon thread.
     *
     * @param factory where lines come from
     */
    public MicrophoneCapture(LineFactory factory) {
        this(factory, runnable -> {
            Thread thread = new Thread(runnable, "voidcraft-lumen-microphone");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * @param factory where lines come from
     * @param threads makes the thread that reads the line
     */
    public MicrophoneCapture(LineFactory factory, ThreadFactory threads) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.threads = Objects.requireNonNull(threads, "threads");
    }

    /**
     * Java Sound's capture lines, from the default device or the one the player chose.
     *
     * @param mixerName the {@link Mixer.Info#getName() name} of the device, as {@link #microphones()} lists it, or
     *     null or blank for the system default
     * @return the factory
     */
    public static LineFactory systemLines(String mixerName) {
        return format -> {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
            TargetDataLine line = (TargetDataLine) (mixerName == null || mixerName.isBlank() ? AudioSystem.getLine(info)
                    : mixer(mixerName).getLine(info));
            // A tenth of a second of buffer: short enough that the tail of a sentence is read promptly on release.
            line.open(format, Math.max(format.getFrameSize(), (int) (format.getFrameRate() / 10)
                    * format.getFrameSize()));
            return new CaptureLine() {
                @Override
                public void start() {
                    line.start();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return line.read(buffer, offset, length);
                }

                @Override
                public int available() {
                    return line.available();
                }

                @Override
                public void stop() {
                    line.stop();
                }

                @Override
                public void close() {
                    line.close();
                }
            };
        };
    }

    /**
     * The devices that can record, by name, for the player to choose from.
     *
     * @return their names, empty when there are none or Java Sound cannot be reached
     */
    public static List<String> microphones() {
        try {
            List<String> names = new ArrayList<>();
            Line.Info target = new Line.Info(TargetDataLine.class);
            for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                if (AudioSystem.getMixer(info).isLineSupported(target)) {
                    names.add(info.getName());
                }
            }
            return List.copyOf(names);
        } catch (RuntimeException | LinkageError e) {
            return List.of();
        }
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
     * Starts recording, when the push-to-talk key goes down. Starting while recording keeps the recording.
     *
     * @return ready, or unavailable with every format's refusal
     */
    public synchronized AudioAvailability start() {
        return open(null);
    }

    /**
     * Starts a continuous capture that hands every read to a sink and keeps nothing, until {@link #stop()}. Starting
     * while a capture of either kind runs keeps that capture.
     *
     * @param sink where the audio goes
     * @return ready, or unavailable with every format's refusal
     */
    public synchronized AudioAvailability stream(FrameSink sink) {
        return open(Objects.requireNonNull(sink, "sink"));
    }

    private AudioAvailability open(FrameSink sink) {
        if (session != null) {
            return AudioAvailability.ready();
        }
        limitReached = false;
        Set<String> refusals = new LinkedHashSet<>();
        for (int channels : CHANNELS) {
            for (int rate : RATES) {
                AudioFormat format = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16, channels,
                        2 * channels, rate, false);
                CaptureLine line;
                try {
                    line = factory.open(format);
                } catch (LineUnavailableException | RuntimeException | LinkageError e) {
                    refusals.add(message(e));
                    continue;
                }
                try {
                    line.start();
                } catch (RuntimeException e) {
                    refusals.add(message(e));
                    closeQuietly(line);
                    continue;
                }
                Session started = new Session(line, format, sink);
                Thread reader = threads.newThread(() -> pump(started));
                started.reader = reader;
                session = started;
                reader.start();
                return AudioAvailability.ready();
            }
        }
        return AudioAvailability.unavailable("no microphone opened at 16, 44.1 or 48 kHz in mono or stereo: "
                + String.join("; ", refusals));
    }

    /**
     * Stops recording, when the push-to-talk key comes up, and hands the recording over.
     *
     * @return what was heard at {@value #TARGET_RATE} Hz, empty when nothing was being recorded
     */
    public Pcm stop() {
        Session stopping;
        synchronized (this) {
            stopping = session;
            session = null;
        }
        if (stopping == null) {
            return Pcm.empty(TARGET_RATE);
        }
        stopping.stopRequested = true;
        stopQuietly(stopping.line);
        boolean ended = join(stopping.reader);
        closeQuietly(stopping.line);
        if (!ended) {
            // Closing a line ends a read that stopping did not; the recording is whatever it had by then.
            join(stopping.reader);
        }
        level = 0.0;
        Pcm heard = Pcm.wrap((int) stopping.format.getSampleRate(),
                toMono(stopping.captured.toByteArray(), stopping.format));
        return Resampler.resample(heard, TARGET_RATE);
    }

    /** @return whether a recording is running, has not reached its limit, and its device has not failed */
    public synchronized boolean capturing() {
        return session != null && !limitReached && !session.ended;
    }

    /** @return whether the current or last recording stopped itself at {@value #MAX_MILLIS} ms */
    public boolean limitReached() {
        return limitReached;
    }

    /** @return the loudness of the last twentieth of a second heard, 0 to 1, for the push-to-talk meter */
    public double level() {
        return level;
    }

    private void pump(Session recording) {
        byte[] chunk = new byte[recording.chunkBytes];
        try {
            while (!recording.stopRequested) {
                if (read(recording, chunk, chunk.length) < 0) {
                    return;
                }
            }
            // What the line buffered before it was stopped is the end of the last word: read it too.
            for (int available = recording.line.available(); available > 0; available = recording.line.available()) {
                if (read(recording, chunk, Math.min(available, chunk.length)) <= 0) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            // A device unplugged mid-sentence: the recording keeps what it had, and stop() hands that over.
            recording.stopRequested = true;
        } finally {
            recording.ended = true;
        }
    }

    /** Reads once; -1 when the recording is full, which stops the line. */
    private int read(Session recording, byte[] chunk, int want) {
        if (recording.sink != null) {
            return stream(recording, chunk, want - want % recording.frameBytes);
        }
        int room = recording.maxBytes - recording.captured.size();
        int length = Math.min(want, room);
        length -= length % recording.frameBytes;
        if (length <= 0) {
            limitReached = true;
            stopQuietly(recording.line);
            return -1;
        }
        int read = recording.line.read(chunk, 0, length);
        if (read > 0) {
            recording.captured.write(chunk, 0, read);
            level = Pcm.rms(toMono(chunk, read, recording.format), 0, read / recording.frameBytes);
        } else if (!recording.stopRequested) {
            // A line that returns nothing without blocking would otherwise spin this thread.
            sleepBriefly();
        }
        return read;
    }

    /** Reads once for a continuous capture and hands what was read to its sink, resampled; nothing is kept. */
    private int stream(Session recording, byte[] chunk, int length) {
        int read = recording.line.read(chunk, 0, length);
        if (read > 0) {
            short[] mono = toMono(chunk, read, recording.format);
            level = Pcm.rms(mono, 0, mono.length);
            short[] frames = Resampler.resample(Pcm.wrap((int) recording.format.getSampleRate(), mono), TARGET_RATE)
                    .array();
            if (frames.length > 0) {
                recording.sink.frames(frames);
            }
        } else if (!recording.stopRequested) {
            sleepBriefly();
        }
        return read;
    }

    private static void sleepBriefly() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static short[] toMono(byte[] bytes, AudioFormat format) {
        return toMono(bytes, bytes.length, format);
    }

    /**
     * 16-bit frames to mono samples, averaging the channels of a stereo line.
     *
     * @param bytes the frames
     * @param length how many bytes of them; a trailing partial frame is ignored
     * @param format their format
     * @return one sample a frame
     */
    static short[] toMono(byte[] bytes, int length, AudioFormat format) {
        int channels = format.getChannels();
        int frameBytes = 2 * channels;
        boolean bigEndian = format.isBigEndian();
        short[] out = new short[length / frameBytes];
        for (int frame = 0; frame < out.length; frame++) {
            int sum = 0;
            for (int channel = 0; channel < channels; channel++) {
                int at = frame * frameBytes + 2 * channel;
                int high = bigEndian ? bytes[at] : bytes[at + 1];
                int low = bigEndian ? bytes[at + 1] : bytes[at];
                sum += (short) ((high << 8) | (low & 0xff));
            }
            out[frame] = (short) (sum / channels);
        }
        return out;
    }

    private static boolean join(Thread thread) {
        try {
            thread.join(JOIN_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return !thread.isAlive();
    }

    private static void stopQuietly(CaptureLine line) {
        try {
            line.stop();
        } catch (RuntimeException ignored) {
            // A line that cannot be stopped is closed next, which ends it either way.
        }
    }

    private static void closeQuietly(CaptureLine line) {
        try {
            line.close();
        } catch (RuntimeException ignored) {
            // Nothing more can be done for a device that will not close; the recording is already kept.
        }
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : " (" + message + ")");
    }

    /** One recording: its line, its format and what it has heard. */
    private static final class Session {

        final CaptureLine line;
        final AudioFormat format;
        final int frameBytes;
        final int chunkBytes;
        final int maxBytes;
        final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        final FrameSink sink;
        volatile boolean stopRequested;
        volatile boolean ended;
        Thread reader;

        Session(CaptureLine line, AudioFormat format, FrameSink sink) {
            this.line = line;
            this.format = format;
            this.sink = sink;
            this.frameBytes = format.getFrameSize();
            int rate = (int) format.getSampleRate();
            this.chunkBytes = Math.max(1, rate / 20) * frameBytes;
            this.maxBytes = (int) (MAX_MILLIS * rate / 1000) * frameBytes;
        }
    }
}
