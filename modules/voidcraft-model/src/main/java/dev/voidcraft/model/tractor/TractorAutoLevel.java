package dev.voidcraft.model.tractor;

/**
 * How much a ship's tractor emitters do by themselves (tractor v2). The level is the ship's, set by her crew at the
 * Tactical or Operations console; the default is {@link TractorTuning#DEFAULT_AUTO_LEVEL}.
 */
public enum TractorAutoLevel {
    /** The crew engages each emitter; only auto re-latch and one assist happen by themselves. */
    MANUAL,
    /** A held hull is a group: help is called, beams latch together, hot beams hand over, a standby waits. */
    AUTO_GROUP,
    /** As AUTO_GROUP, and listed ships of her own crew are caught when they come into reach. */
    AUTO_CATCH;

    /** @return whether the group acts by itself at this level */
    public boolean groups() {
        return this != MANUAL;
    }

    /**
     * The level with this ordinal, as read off the wire or a file.
     *
     * @param ordinal the stored value
     * @return the level, or {@code null} when the value names none
     */
    public static TractorAutoLevel ofOrdinal(int ordinal) {
        TractorAutoLevel[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }
}
