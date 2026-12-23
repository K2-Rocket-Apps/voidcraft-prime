package dev.voidcraft.engine.contact;

/** The sum of the patches of a group that were too small to be reported one by one. */
public record PatchSum(int patches, double crushing, double tearing, double rubbing, int cellsLost) {

    public static final PatchSum NONE = new PatchSum(0, 0.0, 0.0, 0.0, 0);
}
