package dev.voidcraft.model.lock;

/**
 * How well a guided weapon currently knows where its target is, in parts per thousand.
 *
 * <p>This is the authoritative input Issue #26's guidance math consumes instead of raw target
 * state. Zero means guidance is lost this tick; production quality degrades with range/occlusion
 * today and is the seam Issue #34's real sensors/EWAR will drive without an API change.
 *
 * @param partsPerThousand quality, 0..1000
 */
public record LockQuality(int partsPerThousand) {

    public static final LockQuality NONE = new LockQuality(0);
    public static final LockQuality FULL = new LockQuality(1000);

    public LockQuality {
        if (partsPerThousand < 0 || partsPerThousand > 1000) {
            throw new IllegalArgumentException(
                    "partsPerThousand must be 0..1000, got " + partsPerThousand);
        }
    }

    /**
     * Whether guidance has nothing to steer by this tick.
     *
     * @return true when quality is zero
     */
    public boolean isLost() {
        return partsPerThousand == 0;
    }
}
