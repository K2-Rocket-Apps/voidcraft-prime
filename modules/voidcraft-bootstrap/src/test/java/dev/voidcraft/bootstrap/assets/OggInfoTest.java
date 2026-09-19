package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The completeness gate's Ogg reader is hand-written, so it is tested directly against synthetic
 * streams: a gate that reads the wrong bytes would pass a stereo or truncated file and nobody
 * would know, which is exactly the false green the gate exists to prevent.
 */
class OggInfoTest {

    /** One Ogg page: header, one lacing segment per 255 bytes of payload, then the payload. */
    private static byte[] page(long granule, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {'O', 'g', 'g', 'S', 0, 0});
        for (int shift = 0; shift < 64; shift += 8) {
            out.write((int) (granule >> shift) & 0xFF);
        }
        out.writeBytes(new byte[12]); // serial, page sequence, checksum: not read by the gate
        int segments = payload.length / 255 + 1;
        out.write(segments);
        int remaining = payload.length;
        for (int segment = 0; segment < segments; segment++) {
            int lace = Math.min(255, remaining);
            out.write(lace);
            remaining -= lace;
        }
        out.writeBytes(payload);
        return out.toByteArray();
    }

    /** The Vorbis identification header packet: type 1, "vorbis", version, channels, sample rate. */
    private static byte[] identification(int channels, int sampleRate) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(1);
        out.writeBytes("vorbis".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.writeBytes(new byte[4]);
        out.write(channels);
        for (int shift = 0; shift < 32; shift += 8) {
            out.write((sampleRate >> shift) & 0xFF);
        }
        out.writeBytes(new byte[14]); // bitrates, blocksizes, framing
        return out.toByteArray();
    }

    private static byte[] stream(int channels, int sampleRate, long totalSamples) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(page(0, identification(channels, sampleRate)));
        out.writeBytes(page(totalSamples / 2, new byte[300])); // an interior page
        out.writeBytes(page(totalSamples, new byte[40]));
        return out.toByteArray();
    }

    @Test
    @DisplayName("reads channels, sample rate and the last page's granule position as the decoded length")
    void readsAMonoStream() {
        OggInfo info = OggInfo.parse(stream(1, 44100, 22050));
        assertNotNull(info);
        assertEquals(1, info.channels());
        assertEquals(44100, info.sampleRate());
        assertEquals(22050, info.totalSamples());
    }

    @Test
    @DisplayName("a stereo stream reports two channels, so the gate can refuse it")
    void reportsStereo() {
        assertEquals(2, OggInfo.parse(stream(2, 44100, 1000)).channels());
    }

    @Test
    @DisplayName("something that is not an Ogg stream is not parsed")
    void rejectsGarbage() {
        assertNull(OggInfo.parse("RIFFnotogg and some more bytes to pass the header length".getBytes()));
        assertNull(OggInfo.parse(new byte[0]));
        assertNull(OggInfo.parse(new byte[10]));
    }

    @Test
    @DisplayName("an Ogg stream whose first packet is not Vorbis is not parsed")
    void rejectsNonVorbis() {
        byte[] opus = identification(1, 48000);
        opus[1] = 'o'; // "oorbis"
        assertNull(OggInfo.parse(page(0, opus)));
    }

    @Test
    @DisplayName("a file cut off mid-page is not parsed, rather than silently reporting a shorter length")
    void rejectsATruncatedStream() {
        byte[] whole = stream(1, 44100, 22050);
        byte[] cut = java.util.Arrays.copyOf(whole, whole.length - 20);
        assertNull(OggInfo.parse(cut));
    }

    @Test
    @DisplayName("a stream that ends after its identification header decodes to nothing")
    void aHeaderOnlyStreamHasNoSamples() {
        OggInfo info = OggInfo.parse(page(0, identification(1, 44100)));
        assertNotNull(info);
        assertEquals(0, info.totalSamples());
    }
}
