package dev.voidcraft.model.hullfield;

/**
 * Where one emergency breach field is in its life (ADR-0148).
 *
 * <p>Ordinals are append-only persistence and wire keys, and also the {@code phase} block-state values a field
 * block carries: {@link #FORMING}, {@link #STABLE} and {@link #UNSTABLE} name the three states of
 * {@code voidcraft:breach_field}. A {@link #COLLAPSED} field has no blocks.
 */
public enum BreachFieldPhase {

    /** Being projected across the hole: no collision and no seal yet; the client draws the formation. */
    FORMING("forming"),

    /** Up and sealing. */
    STABLE("stable"),

    /** Up and sealing, but low on integrity and visibly failing. */
    UNSTABLE("unstable"),

    /** Down: the hole is open until the field recovers or the hull is repaired. */
    COLLAPSED("collapsed");

    private final String blockStateValue;

    BreachFieldPhase(String blockStateValue) {
        this.blockStateValue = blockStateValue;
    }

    /**
     * The {@code phase} value a field block in this phase carries.
     *
     * @return the lower-case value
     */
    public String blockStateValue() {
        return blockStateValue;
    }

    /**
     * Whether a field in this phase has blocks in its cells.
     *
     * @return false only when collapsed
     */
    public boolean hasBlocks() {
        return this != COLLAPSED;
    }

    /**
     * Whether a field in this phase seals its cells against crew and gas.
     *
     * @return true when stable or unstable
     */
    public boolean seals() {
        return this == STABLE || this == UNSTABLE;
    }

    /**
     * The phase at a wire ordinal.
     *
     * @param ordinal the ordinal
     * @return the phase
     * @throws IllegalArgumentException for an ordinal no phase has
     */
    public static BreachFieldPhase ofOrdinal(int ordinal) {
        BreachFieldPhase[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("no breach field phase " + ordinal);
        }
        return values[ordinal];
    }
}
