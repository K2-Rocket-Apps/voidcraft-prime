package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WavCodecTest {

    private static final short[] SAMPLES = {0, 1, -1, 32767, -32768, 12345, -12345};

    @Test
    @DisplayName("a clip survives encoding and decoding exactly, at any rate")
    void roundTrip() throws Exception {
        for (int rate : new int[] {16_000, 24_000, 44_100, 48_000}) {
            Pcm pcm = new Pcm(rate, SAMPLES);
            assertEquals(pcm, WavCodec.decode(WavCodec.encode(pcm)), "rate " + rate);
        }
        assertEquals(Pcm.empty(24_000), WavCodec.decode(WavCodec.encode(Pcm.empty(24_000))), "an empty clip");
    }

    @Test
    @DisplayName("the header is the 44-byte PCM header sherpa-onnx writes: RIFF size, fmt 16, mono, 16-bit")
    void headerMatchesSherpa() {
        byte[] wav = WavCodec.encode(new Pcm(24_000, SAMPLES));
        ByteBuffer in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(44 + 2 * SAMPLES.length, wav.length);
        assertEquals("RIFF", tag(wav, 0));
        assertEquals(wav.length - 8, in.getInt(4));
        assertEquals("WAVE", tag(wav, 8));
        assertEquals("fmt ", tag(wav, 12));
        assertEquals(16, in.getInt(16));
        assertEquals(1, in.getShort(20), "PCM");
        assertEquals(1, in.getShort(22), "mono");
        assertEquals(24_000, in.getInt(24));
        assertEquals(48_000, in.getInt(28), "byte rate");
        assertEquals(2, in.getShort(32), "block align");
        assertEquals(16, in.getShort(34), "bits");
        assertEquals("data", tag(wav, 36));
        assertEquals(2 * SAMPLES.length, in.getInt(40));
        assertEquals(-32768, in.getShort(44 + 2 * 4), "samples are little-endian and signed");
    }

    @Test
    @DisplayName("chunks other than fmt and data are skipped, odd-sized ones with their pad byte")
    void skipsOtherChunks() throws Exception {
        byte[] plain = WavCodec.encode(new Pcm(16_000, SAMPLES));
        byte[] list = {'L', 'I', 'S', 'T', 3, 0, 0, 0, 'a', 'b', 'c', 0};
        byte[] wav = new byte[plain.length + list.length];
        System.arraycopy(plain, 0, wav, 0, 36);
        System.arraycopy(list, 0, wav, 36, list.length);
        System.arraycopy(plain, 36, wav, 36 + list.length, plain.length - 36);
        ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).putInt(4, wav.length - 8);
        assertArrayEquals(SAMPLES, WavCodec.decode(wav).samples());
    }

    @Test
    @DisplayName("every malformed or unsupported file is refused with its reason, never repaired")
    void refusesMalformed() {
        byte[] good = WavCodec.encode(new Pcm(16_000, SAMPLES));
        refused(Arrays.copyOf(good, 20), "shorter than a header");
        refused(with(good, 0, "RIFX"), "no RIFF/WAVE signature");
        refused(with(good, 8, "AVI "), "no RIFF/WAVE signature");
        refused(withInt(good, 4, good.length), "disagrees with the");
        refused(Arrays.copyOf(good, good.length - 2), "disagrees with the");
        refused(withShort(good, 20, 3), "format 3 is not PCM");
        refused(withShort(good, 22, 2), "2 channels");
        refused(withShort(good, 34, 8), "8 bits");
        refused(withShort(good, 32, 4), "disagree with 16-bit mono");
        refused(withInt(good, 28, 1), "disagree with 16-bit mono");
        refused(withInt(good, 24, 100), "sample rate of 100 Hz");
        refused(withInt(good, 40, 1_000), "runs past the end");
        byte[] tagsOnly = new byte[44];
        ByteBuffer.wrap(tagsOnly).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes(StandardCharsets.US_ASCII))
                .putInt(36).put("WAVELIST".getBytes(StandardCharsets.US_ASCII)).putInt(24);
        refused(tagsOnly, "no fmt chunk");
        refused(with(good, 36, "junk"), "no data chunk");
        byte[] unpadded = Arrays.copyOf(good, good.length + 1);
        ByteBuffer.wrap(unpadded).order(ByteOrder.LITTLE_ENDIAN).putInt(4, unpadded.length - 8)
                .putInt(40, 2 * SAMPLES.length + 1);
        refused(unpadded, "pad byte is missing");
        byte[] odd = Arrays.copyOf(good, good.length + 2);
        ByteBuffer.wrap(odd).order(ByteOrder.LITTLE_ENDIAN).putInt(4, odd.length - 8).putInt(40, 2 * SAMPLES.length
                + 1);
        refused(odd, "not whole 16-bit samples");
        byte[] stray = Arrays.copyOf(good, good.length + 3);
        ByteBuffer.wrap(stray).order(ByteOrder.LITTLE_ENDIAN).putInt(4, stray.length - 8);
        refused(stray, "3 stray bytes");
        byte[] dataFirst = new byte[good.length];
        System.arraycopy(good, 0, dataFirst, 0, 12);
        System.arraycopy(good, 36, dataFirst, 12, good.length - 36);
        System.arraycopy(good, 12, dataFirst, 12 + good.length - 36, 24);
        refused(dataFirst, "before the fmt chunk");
    }

    @Test
    @DisplayName("a file larger than the limit is refused before it is read")
    void refusesOversizedFile(@TempDir Path directory) throws Exception {
        Path huge = directory.resolve("huge.wav");
        try (RandomAccessFile file = new RandomAccessFile(huge.toFile(), "rw")) {
            file.setLength(WavCodec.MAX_BYTES + 1L);
        }
        WavCodec.MalformedWavException refused = assertThrows(WavCodec.MalformedWavException.class,
                () -> WavCodec.read(huge));
        assertTrue(refused.getMessage().contains("more than the"), refused.getMessage());
    }

    @Test
    @DisplayName("write then read through a file gives the clip back")
    void fileRoundTrip(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("clip.wav");
        Pcm pcm = new Pcm(24_000, VoiceFakes.tone(24_000, 440, 0.5, 2_400));
        WavCodec.write(pcm, path);
        assertEquals(44 + 4_800, Files.size(path));
        assertEquals(pcm, WavCodec.read(path));
    }

    private static void refused(byte[] wav, String reason) {
        WavCodec.MalformedWavException refused = assertThrows(WavCodec.MalformedWavException.class,
                () -> WavCodec.decode(wav), reason);
        assertTrue(refused.getMessage().contains(reason), "expected '" + reason + "' in: " + refused.getMessage());
    }

    private static byte[] with(byte[] wav, int offset, String tag) {
        byte[] copy = wav.clone();
        System.arraycopy(tag.getBytes(StandardCharsets.US_ASCII), 0, copy, offset, 4);
        return copy;
    }

    private static byte[] withInt(byte[] wav, int offset, int value) {
        byte[] copy = wav.clone();
        ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value);
        return copy;
    }

    private static byte[] withShort(byte[] wav, int offset, int value) {
        byte[] copy = wav.clone();
        ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN).putShort(offset, (short) value);
        return copy;
    }

    private static String tag(byte[] wav, int offset) {
        return new String(wav, offset, 4, StandardCharsets.US_ASCII);
    }
}
