package dev.voidcraft.engine.contact;

/** Group work without an individual surface patch, including whole fracture planes and smaller contacts. */
public record PatchSum(int patches, double crushing, double tearing, double rubbing, int cellsLost) {

    public static final PatchSum NONE = new PatchSum(0, 0.0, 0.0, 0.0, 0);
}
