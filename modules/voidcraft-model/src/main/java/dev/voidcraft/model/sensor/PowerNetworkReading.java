package dev.voidcraft.model.sensor;

import java.util.Optional;

/**
 * One seat's opaque network label and the members of its current sixteen-entry subsystem report.
 * The exact scalar uses a tag so a legacy node count can never become a selectable power bus.
 */
public record PowerNetworkReading(int index, int version, int members) {
    public static final int MAX_INDEX = 8;
    public static final int MAX_VERSION = 0xfffff;
    private static final long TAG = 1L << 40;

    public PowerNetworkReading {
        if (index < 1 || index > MAX_INDEX || version < 1 || version > MAX_VERSION
                || members <= 0 || members > 0xffff) {
            throw new IllegalArgumentException("invalid disclosed network");
        }
    }

    public DisclosedValue.Exact encode() {
        return new DisclosedValue.Exact(TAG | ((long) version << 20) | ((long) index << 16) | members);
    }

    public static Optional<PowerNetworkReading> decode(DisclosedValue value) {
        if (!(value instanceof DisclosedValue.Exact exact) || (exact.value() >>> 40) != 1) {
            return Optional.empty();
        }
        int index = (int) (exact.value() >>> 16) & 15;
        int version = (int) (exact.value() >>> 20) & MAX_VERSION;
        int members = (int) exact.value() & 0xffff;
        return index > 0 && index <= MAX_INDEX && version != 0 && members != 0
                ? Optional.of(new PowerNetworkReading(index, version, members)) : Optional.empty();
    }
}
