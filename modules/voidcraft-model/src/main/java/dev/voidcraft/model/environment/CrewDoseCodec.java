package dev.voidcraft.model.environment;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The bytes of the crew dose file: a version, a count, then each person's id and dose.
 */
public final class CrewDoseCodec {

    /** Current schema. */
    public static final int VERSION = 1;

    /** Most people one file may hold. */
    public static final int MAX_ENTRIES = 65_536;

    private static final int ENTRY = 24;

    private CrewDoseCodec() {
    }

    /**
     * Encodes doses in a stable order.
     *
     * @param doses each person's dose
     * @return the file bytes
     */
    public static byte[] encode(Map<UUID, CrewDoseState> doses) {
        Objects.requireNonNull(doses, "doses");
        if (doses.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("crew doses exceed " + MAX_ENTRIES + " entries");
        }
        ByteBuffer out = ByteBuffer.allocate(5 + doses.size() * ENTRY);
        out.put((byte) VERSION);
        out.putInt(doses.size());
        for (Map.Entry<UUID, CrewDoseState> entry : new TreeMap<>(doses).entrySet()) {
            out.putLong(entry.getKey().getMostSignificantBits());
            out.putLong(entry.getKey().getLeastSignificantBits());
            out.putLong(entry.getValue().accumulatedNanoGray());
        }
        return out.array();
    }

    /**
     * Decodes a file written by {@link #encode}.
     *
     * @param bytes the file bytes
     * @return each person's dose
     * @throws IllegalArgumentException on a newer version or a damaged file
     */
    public static Map<UUID, CrewDoseState> decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < 5) {
            throw new IllegalArgumentException("crew dose file is " + bytes.length + " bytes");
        }
        ByteBuffer in = ByteBuffer.wrap(bytes);
        int version = in.get() & 0xff;
        if (version != VERSION) {
            throw new IllegalArgumentException("crew dose version " + version + " is not " + VERSION);
        }
        int count = in.getInt();
        if (count < 0 || count > MAX_ENTRIES || in.remaining() != count * ENTRY) {
            throw new IllegalArgumentException("crew dose file count " + count + " does not match its length");
        }
        Map<UUID, CrewDoseState> doses = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            UUID who = new UUID(in.getLong(), in.getLong());
            doses.put(who, new CrewDoseState(in.getLong()));
        }
        return Map.copyOf(doses);
    }
}
