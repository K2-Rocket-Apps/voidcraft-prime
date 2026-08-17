package dev.voidcraft.domain.space;

/**
 * The bounds on sector activity (ADR-0025 D5).
 *
 * <p>These are the numbers that stop "space is big" from meaning "the server keeps all of it
 * loaded". A sector is only active while something is in it, an active sector is the unit a chunk
 * ticket is taken for, and both counts are capped rather than merely observed.
 *
 * @param maxActiveShipsPerSector how many hulls one sector may hold
 * @param maxActiveSectors how many sectors may be active at once across the server
 * @param dormancyGraceTicks how long an empty sector stays active before going dormant
 */
public record SectorPolicy(
        int maxActiveShipsPerSector, int maxActiveSectors, long dormancyGraceTicks) {

    public SectorPolicy {
        if (maxActiveShipsPerSector < 1) {
            throw new IllegalArgumentException(
                    "maxActiveShipsPerSector must be positive, got " + maxActiveShipsPerSector);
        }
        if (maxActiveSectors < 1) {
            throw new IllegalArgumentException(
                    "maxActiveSectors must be positive, got " + maxActiveSectors);
        }
        if (dormancyGraceTicks < 0) {
            throw new IllegalArgumentException(
                    "dormancyGraceTicks must not be negative, got " + dormancyGraceTicks);
        }
    }

    /**
     * The production policy: 32 hulls a sector, 64 active sectors, a 200-tick (10 s) grace.
     *
     * <p>The grace exists so that a ship crossing a boundary and coming straight back does not
     * make the server drop and retake a chunk ticket twice in a second.
     *
     * @return the standard policy
     */
    public static SectorPolicy standard() {
        return new SectorPolicy(32, 64, 200L);
    }
}
