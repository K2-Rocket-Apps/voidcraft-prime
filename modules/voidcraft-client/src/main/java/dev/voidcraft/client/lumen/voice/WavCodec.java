package dev.voidcraft.client.lumen.voice;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads and writes the one WAV shape the voice pipeline exchanges with sherpa-onnx: RIFF, PCM (format 1), one
 * channel, 16 bits, little-endian (ADR-0136 D11). sherpa-onnx writes exactly that 44-byte header and reads it back.
 *
 * <p>Anything else is refused with the reason, never repaired. The file comes from a helper process this mod did not
 * build, and a header whose sizes disagree with the bytes is how a truncated write or a different program's output
 * shows itself; guessing at it would play noise at the player or feed it to the recognizer. A file is also refused
 * before it is read when it is larger than {@link #MAX_BYTES}, so a runaway process cannot make the game allocate an
 * unbounded buffer.
 */
public final class WavCodec {

    /** The largest file accepted: about eleven minutes of 24 kHz speech, far beyond any one sentence. */
    public static final int MAX_BYTES = 32 * 1024 * 1024;

    private static final int HEADER_BYTES = 44;
    private static final int FORMAT_PCM = 1;

    private WavCodec() {
    }

    /** Why a WAV was refused. */
    public static final class MalformedWavException extends IOException {

        private static final long serialVersionUID = 1L;

        MalformedWavException(String message) {
            super("not a 16-bit mono PCM WAV: " + message);
        }
    }

    /**
     * Encodes a clip as a 44-byte-header PCM WAV.
     *
     * @param pcm the clip
     * @return the file's bytes
     */
    public static byte[] encode(Pcm pcm) {
        short[] samples = pcm.array();
        int dataBytes = samples.length * 2;
        ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        out.put(ascii("RIFF")).putInt(36 + dataBytes).put(ascii("WAVE"));
        out.put(ascii("fmt ")).putInt(16).putShort((short) FORMAT_PCM).putShort((short) 1);
        out.putInt(pcm.sampleRate()).putInt(pcm.sampleRate() * 2).putShort((short) 2).putShort((short) 16);
        out.put(ascii("data")).putInt(dataBytes);
        for (short sample : samples) {
            out.putShort(sample);
        }
        return out.array();
    }

    /**
     * Writes a clip to a file, replacing it.
     *
     * @param pcm the clip
     * @param path where
     * @throws IOException when it cannot be written
     */
    public static void write(Pcm pcm, Path path) throws IOException {
        Files.write(path, encode(pcm));
    }

    /**
     * Reads a file, refusing it before reading when it is larger than {@link #MAX_BYTES}.
     *
     * @param path the file
     * @return the clip
     * @throws MalformedWavException when it is not a 16-bit mono PCM WAV
     * @throws IOException when it cannot be read
     */
    public static Pcm read(Path path) throws IOException {
        long size = Files.size(path);
        if (size > MAX_BYTES) {
            throw new MalformedWavException(size + " bytes is more than the " + MAX_BYTES + " accepted");
        }
        return decode(Files.readAllBytes(path));
    }

    /**
     * Decodes a file's bytes. Chunks other than {@code fmt } and {@code data} (a {@code LIST} of tags, say) are
     * skipped; everything the clip depends on is checked against everything else.
     *
     * @param bytes the file
     * @return the clip
     * @throws MalformedWavException when it is not a 16-bit mono PCM WAV
     */
    public static Pcm decode(byte[] bytes) throws MalformedWavException {
        if (bytes.length > MAX_BYTES) {
            throw new MalformedWavException(bytes.length + " bytes is more than the " + MAX_BYTES + " accepted");
        }
        if (bytes.length < HEADER_BYTES) {
            throw new MalformedWavException(bytes.length + " bytes is shorter than a header");
        }
        ByteBuffer in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (!tag(in, 0).equals("RIFF") || !tag(in, 8).equals("WAVE")) {
            throw new MalformedWavException("no RIFF/WAVE signature");
        }
        long riffSize = Integer.toUnsignedLong(in.getInt(4));
        if (riffSize + 8 != bytes.length) {
            throw new MalformedWavException("the RIFF size " + riffSize + " disagrees with the " + bytes.length
                    + "-byte file");
        }
        int end = bytes.length;
        int position = 12;
        int sampleRate = -1;
        int dataOffset = -1;
        int dataBytes = -1;
        while (position + 8 <= end) {
            String id = tag(in, position);
            long size = Integer.toUnsignedLong(in.getInt(position + 4));
            int body = position + 8;
            if (size > end - body) {
                throw new MalformedWavException("chunk '" + printable(id) + "' of " + size + " bytes runs past the"
                        + " end of the file");
            }
            if (id.equals("fmt ")) {
                if (sampleRate != -1) {
                    throw new MalformedWavException("two fmt chunks");
                }
                sampleRate = format(in, body, (int) size);
            } else if (id.equals("data")) {
                if (dataOffset != -1) {
                    throw new MalformedWavException("two data chunks");
                }
                if (sampleRate == -1) {
                    throw new MalformedWavException("the data chunk comes before the fmt chunk");
                }
                dataOffset = body;
                dataBytes = (int) size;
            }
            // RIFF pads every odd-sized chunk to an even boundary.
            position = body + (int) size + (int) (size & 1);
        }
        if (position < end) {
            throw new MalformedWavException((end - position) + " stray bytes after the last chunk");
        }
        if (position > end) {
            throw new MalformedWavException("the last chunk's pad byte is missing");
        }
        if (sampleRate == -1) {
            throw new MalformedWavException("no fmt chunk");
        }
        if (dataOffset == -1) {
            throw new MalformedWavException("no data chunk");
        }
        if ((dataBytes & 1) != 0) {
            throw new MalformedWavException("a data chunk of " + dataBytes + " bytes is not whole 16-bit samples");
        }
        short[] samples = new short[dataBytes / 2];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = in.getShort(dataOffset + 2 * i);
        }
        return Pcm.wrap(sampleRate, samples);
    }

    private static int format(ByteBuffer in, int body, int size) throws MalformedWavException {
        if (size < 16) {
            throw new MalformedWavException("a fmt chunk of " + size + " bytes");
        }
        int formatTag = Short.toUnsignedInt(in.getShort(body));
        int channels = Short.toUnsignedInt(in.getShort(body + 2));
        long sampleRate = Integer.toUnsignedLong(in.getInt(body + 4));
        long byteRate = Integer.toUnsignedLong(in.getInt(body + 8));
        int blockAlign = Short.toUnsignedInt(in.getShort(body + 12));
        int bitsPerSample = Short.toUnsignedInt(in.getShort(body + 14));
        if (formatTag != FORMAT_PCM) {
            throw new MalformedWavException("format " + formatTag + " is not PCM (1)");
        }
        if (channels != 1) {
            throw new MalformedWavException(channels + " channels, not 1");
        }
        if (bitsPerSample != 16) {
            throw new MalformedWavException(bitsPerSample + " bits a sample, not 16");
        }
        if (sampleRate < Pcm.MIN_SAMPLE_RATE || sampleRate > Pcm.MAX_SAMPLE_RATE) {
            throw new MalformedWavException("a sample rate of " + sampleRate + " Hz");
        }
        if (blockAlign != 2 || byteRate != sampleRate * 2) {
            throw new MalformedWavException("block align " + blockAlign + " and byte rate " + byteRate
                    + " disagree with 16-bit mono at " + sampleRate + " Hz");
        }
        return (int) sampleRate;
    }

    private static String tag(ByteBuffer in, int offset) {
        byte[] four = new byte[4];
        in.get(offset, four);
        return new String(four, StandardCharsets.ISO_8859_1);
    }

    private static String printable(String id) {
        StringBuilder out = new StringBuilder();
        for (char c : id.toCharArray()) {
            out.append(c >= 0x20 && c < 0x7f ? c : '?');
        }
        return out.toString();
    }

    private static byte[] ascii(String tag) {
        return tag.getBytes(StandardCharsets.US_ASCII);
    }
}
