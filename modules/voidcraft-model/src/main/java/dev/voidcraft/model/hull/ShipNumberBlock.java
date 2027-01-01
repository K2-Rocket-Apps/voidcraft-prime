package dev.voidcraft.model.hull;

/** Permanent numbers use a 14-bit world prefix and a 40-bit counter. Block zero preserves converted identities. */
public record ShipNumberBlock(int value) {
    private static final int BITS = 40;
    public static final int COUNT = 1 << 14;
    public static final long LIMIT = (long) COUNT << BITS;

    public ShipNumberBlock {
        if (value < 0 || value >= COUNT) {
            throw new IllegalArgumentException("invalid ship number block " + value);
        }
    }

    public long first() {
        return ((long) value << BITS) + 1;
    }

    /** The exclusive bound can be saved as a counter to record exhaustion. It cannot be issued by this block. */
    public long limit() {
        return (value + 1L) << BITS;
    }

    public boolean contains(long number) {
        return number > 0 && (number >>> BITS) == value;
    }

    public void checkCounter(long next) {
        if (next < first() || next > limit()) {
            throw new IllegalArgumentException("counter " + next + " is outside world block " + value);
        }
    }
}
