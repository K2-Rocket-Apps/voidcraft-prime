package dev.voidcraft.model.collision;

/**
 * Issue #677 (D1): what a surviving cell looks like and means, derived from its one stored integrity value and its
 * material's {@link MechanicalMaterialProfile.DeformationStages} thresholds. It is never stored: a phaser scar and a
 * crash dent of the same integrity are the same stage, and repair that restores integrity restores the stage.
 * A removed cell has no stage; it is simply gone (or its remnant is a block of its own).
 */
public enum DeformationStage {
    /** Full integrity. */
    INTACT,
    /** Some integrity lost, below the material's dented threshold: no visible change. */
    STRAINED,
    /** At least the dented threshold lost. */
    DENTED,
    /** At least the crushed threshold lost: one more blow is likely to remove it. */
    CRUSHED;

    /**
     * @param stages the material's thresholds
     * @param maximum the cell's pristine integrity
     * @param remaining the cell's stored integrity
     * @return the stage
     */
    public static DeformationStage of(MechanicalMaterialProfile.DeformationStages stages, int maximum,
            int remaining) {
        int coarse = stages.stage(maximum, remaining);
        return coarse == 2 ? CRUSHED : coarse == 1 ? DENTED : remaining == maximum ? INTACT : STRAINED;
    }

    /** @return whether a client should draw this cell differently from a pristine one */
    public boolean visible() {
        return this == DENTED || this == CRUSHED;
    }
}
