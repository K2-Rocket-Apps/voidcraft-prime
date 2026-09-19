package dev.voidcraft.bootstrap.assets;

/**
 * What {@code ClientAssetCompletenessTest} needs from an Ogg Vorbis file: channels and sample rate
 * from the identification header on the first page, and the decoded length from the last page's
 * granule position.
 *
 * <p>Hand-parsed rather than decoded: the module has no audio library, and the facts the gate
 * asserts are fixed-offset fields in the container's own framing. It is a container check, not a
 * decode — it does not verify page checksums or that the packets inside decode — but it refuses a
 * stream cut off mid-page, which a reader that just stopped at the end of the bytes would report as
 * a shorter, perfectly valid file. Tested directly by {@code OggInfoTest}.
 *
 * @param channels the Vorbis channel count
 * @param sampleRate the sample rate in hertz
 * @param totalSamples the decoded length in samples per channel, from the last page's granule position
 */
record OggInfo(int channels, int sampleRate, long totalSamples) {

    private static final int PAGE_HEADER_BYTES = 27;

    /**
     * Reads a stream.
     *
     * @param bytes a whole {@code .ogg} file
     * @return what was read, or null when the bytes are not a complete Ogg Vorbis stream
     */
    static OggInfo parse(byte[] bytes) {
        int channels = -1;
        int sampleRate = -1;
        long granule = -1;
        int position = 0;
        boolean first = true;
        while (position + PAGE_HEADER_BYTES <= bytes.length) {
            if (bytes[position] != 'O' || bytes[position + 1] != 'g'
                    || bytes[position + 2] != 'g' || bytes[position + 3] != 'S') {
                return null;
            }
            int segments = bytes[position + 26] & 0xFF;
            int payloadStart = position + PAGE_HEADER_BYTES + segments;
            if (payloadStart > bytes.length) {
                return null;
            }
            int payloadLength = 0;
            for (int segment = 0; segment < segments; segment++) {
                payloadLength += bytes[position + PAGE_HEADER_BYTES + segment] & 0xFF;
            }
            if (payloadStart + payloadLength > bytes.length) {
                return null;
            }
            granule = readLongLittleEndian(bytes, position + 6, 8);
            if (first) {
                // Packet type 1 (identification), "vorbis", version (4), channels (1), rate (4).
                boolean vorbis = payloadLength >= 16 && bytes[payloadStart] == 1
                        && bytes[payloadStart + 1] == 'v' && bytes[payloadStart + 2] == 'o'
                        && bytes[payloadStart + 3] == 'r' && bytes[payloadStart + 4] == 'b'
                        && bytes[payloadStart + 5] == 'i' && bytes[payloadStart + 6] == 's';
                if (!vorbis) {
                    return null;
                }
                channels = bytes[payloadStart + 11] & 0xFF;
                sampleRate = (int) readLongLittleEndian(bytes, payloadStart + 12, 4);
                first = false;
            }
            position = payloadStart + payloadLength;
        }
        return channels < 0 ? null : new OggInfo(channels, sampleRate, granule);
    }

    private static long readLongLittleEndian(byte[] bytes, int offset, int width) {
        long value = 0;
        for (int index = 0; index < width; index++) {
            value |= (bytes[offset + index] & 0xFFL) << (8 * index);
        }
        return value;
    }
}
