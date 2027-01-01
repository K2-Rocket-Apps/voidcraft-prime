package dev.voidcraft.model.survey;

/**
 * ADR-0193: why her charting instruments are or are not reading ahead of her in warp, as her crew are told it. When
 * none of them works, it says the reason to look for, as {@code WarpScanProjection.Status} does for the warp scanner:
 * the reason nearest to working, so a crew whose scanner is only unpowered is not told it is broken. Append only: its
 * ordinal crosses the wire.
 */
public enum SurveyAheadStatus {
    /** At least one of her planet, far planet or solar system scanners reads the end of her lane now. */
    READING,
    /** Every one that works has read all it can of the end of her lane: there is nothing left for it to read there. */
    READ_ALL,
    /** She carries no planet, far planet or solar system scanner. */
    NO_SCANNER,
    /** She carries one, intact, but her power does not serve it. */
    UNPOWERED,
    /** She carries one, but none is healthy enough to read: knocked out or below its minimum health. */
    DAMAGED,
    /** Every one she carries is destroyed. */
    DESTROYED,
    /** She is not in warp on a lane: nothing is read ahead. */
    IDLE;

    /** @return whether her instruments are working on the end of her lane (reading, or done reading) */
    public boolean working() {
        return this == READING || this == READ_ALL;
    }
}
