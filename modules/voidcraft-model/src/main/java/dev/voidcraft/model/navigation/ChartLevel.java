package dev.voidcraft.model.navigation;

/**
 * How much one knower (a ship's navigation charts) knows about one destination or lane (ADR-0169 D4).
 *
 * <p>Ordered: each level includes everything the one before it discloses. <b>Append-only</b>: the navigation save
 * writes the ordinal.
 */
public enum ChartLevel {

    /** Nothing: the destination is not disclosed at all, not even that it exists. */
    UNCHARTED,

    /** Its existence, name, place in the hierarchy and position. Hazards, security and anomalies are unknown. */
    CHARTED,

    /** Surveyed: what a survey can see of its hazards, obstacles, anomalies, security and faction. */
    SURVEYED,

    /**
     * Resolved (ADR-0184 D5, plan open question 14): surveyed by a capital-or-larger planet scanner, which names a
     * partly concealed feature as a survey names an open one. A hidden feature stays hidden.
     */
    RESOLVED;

    /**
     * @param other another level
     * @return the higher of the two
     */
    public ChartLevel max(ChartLevel other) {
        return other.ordinal() > ordinal() ? other : this;
    }

    /**
     * @param other another level
     * @return whether this level discloses at least what {@code other} does
     */
    public boolean atLeast(ChartLevel other) {
        return ordinal() >= other.ordinal();
    }
}
