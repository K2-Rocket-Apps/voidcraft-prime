package dev.voidcraft.client.lumen.voice;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Two developer-only seams for testing Lumen's whole voice pipeline in a real client without a person at the
 * microphone (Issue #526). Both are off unless their system property is set, and each says so in the log when it is:
 *
 * <ul>
 *   <li><b>{@value #MIC_WAV}={@code <file.wav>}</b> replaces every microphone Lumen opens (push-to-talk's and the wake
 *       word's) with that file: each time a capture opens, the file plays from its start at real-time pace, then the
 *       capture hears silence until it is closed. It goes through {@link MicrophoneCapture}'s own line seam, so the
 *       detector, the spotter and the recognizer get it exactly as they would get a microphone.</li>
 *   <li><b>{@value #SPEAKER_TEE}={@code <directory>}</b> writes every clip Lumen plays (the chime, the
 *       acknowledgement, each sentence of a reply, the preview) to a WAV in that directory, at the volume it is
 *       played at, as well as playing it: {@code lumen-0001-chime.wav}, {@code lumen-0002-acknowledgement.wav},
 *       {@code lumen-0003-speech-1-0.wav}, numbered in the order they started.</li>
 * </ul>
 *
 * <p>Neither sends anything anywhere; the tee writes only to the directory named. They exist so a harness can say
 * "Lumen, raise shields." into a running client and check that a chime and a spoken reply came out.
 */
public final class DevAudio {

    /** The property naming a WAV file to hear instead of the microphone. */
    public static final String MIC_WAV = "voidcraft.lumen.dev.micWav";

    /** The property naming a directory to write every played clip to. */
    public static final String SPEAKER_TEE = "voidcraft.lumen.dev.speakerTee";

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen/voice");

    private DevAudio() {
    }

    /**
     * The microphones Lumen records from: the system's, or the WAV {@value #MIC_WAV} names.
     *
     * @return the line factory
     */
    public static MicrophoneCapture.LineFactory microphoneLines() {
        String file = System.getProperty(MIC_WAV, "");
        if (file.isBlank()) {
            return MicrophoneCapture.systemLines(null);
        }
        Path wav = Path.of(file);
        LOG.warn("developer seam -D{}: every Lumen microphone hears {} instead of a device", MIC_WAV, wav);
        return wavLines(wav, System::nanoTime);
    }

    /**
     * The tee {@value #SPEAKER_TEE} asks for, if it does.
     *
     * @return the tap, empty when the property is not set
     */
    public static Optional<AudioPlayer.Tap> speakerTee() {
        String directory = System.getProperty(SPEAKER_TEE, "");
        if (directory.isBlank()) {
            return Optional.empty();
        }
        Path into = Path.of(directory);
        LOG.warn("developer seam -D{}: every clip Lumen plays is also written to {}", SPEAKER_TEE, into);
        return Optional.of(tee(into));
    }

    /**
     * A tap that writes each clip to a numbered WAV in a directory, made when the first clip comes. Numbering goes on
     * after the highest number already there, so a second session's clips never overwrite the first's.
     *
     * @param directory where
     * @return the tap
     */
    static AudioPlayer.Tap tee(Path directory) {
        AtomicInteger sequence = new AtomicInteger(highestNumber(directory));
        return (label, played) -> {
            String safe = label.replaceAll("[^A-Za-z0-9._-]", "_");
            Path file = directory.resolve(String.format(Locale.ROOT, "lumen-%04d-%s.wav", sequence.incrementAndGet(),
                    safe));
            try {
                Files.createDirectories(directory);
                WavCodec.write(played, file);
                LOG.info("speaker tee: {} ({} ms) -> {}", label, played.durationMillis(), file);
            } catch (IOException unwritable) {
                LOG.warn("speaker tee could not write {}: {}", file, unwritable.getMessage());
            }
        };
    }

    private static int highestNumber(Path directory) {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (var files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.matches("lumen-\\d{4,}-.*"))
                    .mapToInt(name -> Integer.parseInt(name.substring(6, name.indexOf('-', 6)))).max().orElse(0);
        } catch (IOException | NumberFormatException unreadable) {
            return 0;
        }
    }

    /**
     * Capture lines that play a WAV file at real-time pace, then silence. Only mono is offered, at whatever rate is
     * asked for first: {@link MicrophoneCapture} asks for 16 kHz mono first.
     *
     * @param wav the file
     * @param nanoClock the clock that paces it
     * @return the factory
     */
    static MicrophoneCapture.LineFactory wavLines(Path wav, LongSupplier nanoClock) {
        Objects.requireNonNull(wav, "wav");
        return format -> {
            if (format.getChannels() != 1 || format.getSampleSizeInBits() != 16 || format.isBigEndian()) {
                throw new LineUnavailableException("the -D" + MIC_WAV + " microphone is 16-bit mono only");
            }
            Pcm audio;
            try {
                audio = Resampler.resample(WavCodec.read(wav), (int) format.getSampleRate());
            } catch (IOException unreadable) {
                throw new LineUnavailableException("the -D" + MIC_WAV + " file " + wav + " could not be read: "
                        + unreadable.getMessage());
            }
            return new WavLine(format, AudioPlayer.littleEndian(audio.array()), nanoClock);
        };
    }

    /** A capture line playing bytes at the rate its format says, then zeros. */
    static final class WavLine implements MicrophoneCapture.CaptureLine {

        private final byte[] audio;
        private final double bytesPerNano;
        private final LongSupplier nanoClock;
        private long startedAt;
        private long delivered;
        private volatile boolean stopped;

        WavLine(AudioFormat format, byte[] audio, LongSupplier nanoClock) {
            this.audio = audio;
            this.bytesPerNano = format.getSampleRate() * format.getFrameSize() / 1e9;
            this.nanoClock = nanoClock;
        }

        @Override
        public synchronized void start() {
            startedAt = nanoClock.getAsLong();
            stopped = false;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            int wanted = length - length % 2;
            while (!stopped && due() - delivered < wanted) {
                try {
                    Thread.sleep(5);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
            if (stopped) {
                return 0;
            }
            synchronized (this) {
                for (int i = 0; i < wanted; i++) {
                    long at = delivered + i;
                    buffer[offset + i] = at < audio.length ? audio[(int) at] : 0;
                }
                delivered += wanted;
            }
            return wanted;
        }

        @Override
        public synchronized int available() {
            long ready = due() - delivered;
            return (int) Math.max(0, Math.min(Integer.MAX_VALUE, ready - ready % 2));
        }

        @Override
        public void stop() {
            stopped = true;
        }

        @Override
        public void close() {
            stopped = true;
        }

        private long due() {
            return (long) ((nanoClock.getAsLong() - startedAt) * bytesPerNano);
        }
    }
}
