package dev.voidcraft.model.sensor;

/** Sparse DEEP shield bank. One existing scalar per raised face, carrying its ordinal and bank mask. */
public record ShieldFaceReading(int face, int mask, int permille) {
    private static final long TAG = 1L << 24;

    public ShieldFaceReading {
        if (face < 0 || face >= 6 || mask <= 0 || mask >= 64 || (mask & (1 << face)) == 0
                || permille < 0 || permille > 1000) {
            throw new IllegalArgumentException("invalid shield reading");
        }
    }

    public long encode() {
        return TAG | mask << 13 | face << 10 | permille;
    }

    public static java.util.Optional<ShieldFaceReading> decode(long value) {
        int face = (int) (value >> 10 & 7), mask = (int) (value >> 13 & 63), charge = (int) (value & 1023);
        if ((value & ~0x7ffffL) != TAG || face >= 6 || (mask & (1 << face)) == 0 || charge > 1000) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new ShieldFaceReading(face, mask, charge));
    }

    /** Old and complete banks use the original untagged charge. */
    public static long charge(long value) {
        return decode(value).map(r -> (long) r.permille).orElse(value);
    }
}
