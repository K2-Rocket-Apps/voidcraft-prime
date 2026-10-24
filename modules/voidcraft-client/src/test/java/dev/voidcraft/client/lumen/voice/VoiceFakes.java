package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;

/** Fakes for the voice tests: a process runner, sound lines, and tones. Nothing here starts a process or a device. */
final class VoiceFakes {

    private VoiceFakes() {
    }

    /** A sine tone. */
    static short[] tone(int sampleRate, double hertz, double amplitude, int samples) {
        short[] out = new short[samples];
        for (int i = 0; i < samples; i++) {
            out[i] = (short) Math.round(amplitude * 32767.0 * Math.sin(2.0 * Math.PI * hertz * i / sampleRate));
        }
        return out;
    }

    /** The amplitude of one frequency in a clip, by correlation with a sine and a cosine (a one-bin DFT). */
    static double amplitudeAt(short[] samples, int sampleRate, double hertz) {
        double sine = 0.0;
        double cosine = 0.0;
        for (int i = 0; i < samples.length; i++) {
            double angle = 2.0 * Math.PI * hertz * i / sampleRate;
            sine += samples[i] * Math.sin(angle);
            cosine += samples[i] * Math.cos(angle);
        }
        return 2.0 * Math.hypot(sine, cosine) / samples.length / 32767.0;
    }

    /** A process runner that records what it was asked to start and plays a scripted process. */
    static final class FakeRunner implements ProcessRunner {

        final List<Spec> started = new CopyOnWriteArrayList<>();
        private final Function<Spec, FakeProcess> behaviour;

        FakeRunner(Function<Spec, FakeProcess> behaviour) {
            this.behaviour = behaviour;
        }

        @Override
        public Running start(Spec spec) throws IOException {
            started.add(spec);
            FakeProcess process = behaviour.apply(spec);
            if (process == null) {
                throw new IOException("no such program");
            }
            return process;
        }
    }

    /** A scripted process: one that has exited, or one that runs until it is stopped. */
    static final class FakeProcess implements ProcessRunner.Running {

        final AtomicInteger stops = new AtomicInteger();
        final CountDownLatch waiting = new CountDownLatch(1);
        private final CountDownLatch ended = new CountDownLatch(1);
        private final String stdout;
        private final String stderr;
        private volatile Integer exit;

        private FakeProcess(Integer exit, String stdout, String stderr) {
            this.exit = exit;
            this.stdout = stdout;
            this.stderr = stderr;
            if (exit != null) {
                ended.countDown();
            }
        }

        static FakeProcess exited(int code, String stdout, String stderr) {
            return new FakeProcess(code, stdout, stderr);
        }

        static FakeProcess hanging() {
            return new FakeProcess(null, "", "");
        }

        @Override
        public boolean alive() {
            return exit == null;
        }

        @Override
        public Optional<Integer> waitFor(long timeoutMillis) throws InterruptedException {
            waiting.countDown();
            return ended.await(timeoutMillis, TimeUnit.MILLISECONDS) ? Optional.of(exit) : Optional.empty();
        }

        @Override
        public String stdout() {
            return stdout;
        }

        @Override
        public String stderr() {
            return stderr;
        }

        @Override
        public void stop() {
            stops.incrementAndGet();
            if (exit == null) {
                exit = 143;
            }
            ended.countDown();
        }
    }

    /** An output line that keeps what it is given. With a gate, every write waits until the gate opens or it stops. */
    static final class FakeSpeakerLine implements AudioPlayer.PlaybackLine {

        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        final AudioFormat format;
        final CountDownLatch firstWrite = new CountDownLatch(1);
        private final CountDownLatch gate;
        private final CountDownLatch stopped = new CountDownLatch(1);
        volatile boolean started;
        volatile boolean closed;
        volatile int drains;

        FakeSpeakerLine(AudioFormat format, CountDownLatch gate) {
            this.format = format;
            this.gate = gate;
        }

        @Override
        public void start() {
            started = true;
        }

        @Override
        public int write(byte[] buffer, int offset, int length) {
            firstWrite.countDown();
            if (gate != null) {
                try {
                    while (gate.getCount() > 0 && stopped.getCount() > 0) {
                        gate.await(5, TimeUnit.MILLISECONDS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
            if (stopped.getCount() == 0) {
                return 0;
            }
            synchronized (written) {
                written.write(buffer, offset, length);
            }
            return length;
        }

        @Override
        public void drain() {
            drains++;
        }

        @Override
        public void stop() {
            stopped.countDown();
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
            closed = true;
        }

        byte[] bytes() {
            synchronized (written) {
                return written.toByteArray();
            }
        }

        boolean wasStopped() {
            return stopped.getCount() == 0;
        }
    }

    /** Opens fake output lines, or refuses with the given error. */
    static final class FakeSpeakers implements AudioPlayer.LineFactory {

        final List<FakeSpeakerLine> opened = new CopyOnWriteArrayList<>();
        volatile CountDownLatch gate;
        volatile Throwable refusal;

        @Override
        public AudioPlayer.PlaybackLine open(AudioFormat format) throws LineUnavailableException {
            Throwable error = refusal;
            if (error instanceof LineUnavailableException unavailable) {
                throw unavailable;
            }
            if (error instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (error instanceof Error fatal) {
                throw fatal;
            }
            FakeSpeakerLine line = new FakeSpeakerLine(format, gate);
            opened.add(line);
            return line;
        }

        /** Everything written to every line, in order, as samples. */
        short[] samples() {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            for (FakeSpeakerLine line : opened) {
                byte[] bytes = line.bytes();
                all.write(bytes, 0, bytes.length);
            }
            byte[] bytes = all.toByteArray();
            short[] out = new short[bytes.length / 2];
            for (int i = 0; i < out.length; i++) {
                out[i] = (short) ((bytes[2 * i + 1] << 8) | (bytes[2 * i] & 0xff));
            }
            return out;
        }
    }

    /**
     * A capture line that delivers recorded frames as fast as they are read, holding back its last {@code tail}
     * bytes until it is stopped, as a real line's buffer does when the key comes up, and then blocks.
     */
    static final class FakeMicrophoneLine implements MicrophoneCapture.CaptureLine {

        final AudioFormat format;
        private final byte[] audio;
        private final int tail;
        private int position;
        private boolean stopped;
        volatile boolean started;
        volatile boolean closed;

        FakeMicrophoneLine(AudioFormat format, byte[] audio, int tail) {
            this.format = format;
            this.audio = audio;
            this.tail = tail;
        }

        @Override
        public void start() {
            started = true;
        }

        @Override
        public synchronized int read(byte[] buffer, int offset, int length) {
            while (!stopped && position >= audio.length - tail) {
                try {
                    wait(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
            int limit = stopped ? audio.length : audio.length - tail;
            int count = Math.min(length, limit - position);
            count -= count % format.getFrameSize();
            if (count <= 0) {
                return 0;
            }
            System.arraycopy(audio, position, buffer, offset, count);
            position += count;
            return count;
        }

        @Override
        public synchronized int available() {
            return stopped ? audio.length - position : Math.max(0, audio.length - tail - position);
        }

        @Override
        public synchronized void stop() {
            stopped = true;
            notifyAll();
        }

        @Override
        public void close() {
            closed = true;
        }

        /** Whether everything but the held-back tail has been read. */
        synchronized boolean deliveredAllButTail() {
            return position >= audio.length - tail;
        }
    }

    /** 16-bit little-endian frames of the given channels. */
    static byte[] frames(short[]... channels) {
        int frames = channels[0].length;
        byte[] out = new byte[frames * channels.length * 2];
        int at = 0;
        for (int frame = 0; frame < frames; frame++) {
            for (short[] channel : channels) {
                out[at++] = (byte) channel[frame];
                out[at++] = (byte) (channel[frame] >> 8);
            }
        }
        return out;
    }

    /** Waits for a condition, failing after five seconds. */
    static void await(java.util.function.BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting until " + what);
            }
            Thread.sleep(2);
        }
    }
}
