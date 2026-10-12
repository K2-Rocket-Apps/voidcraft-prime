package dev.voidcraft.bootstrap.scenario.cosco;

/**
 * What a smaller hull of the Cosco family needs that a pure scaling of her fractions would not give it
 * (Issue #337).
 *
 * <p>The silhouette and plan are derived from the length, as fractions of it. A person is the same size
 * on every hull, though: a stairwell, a corridor and a crawlway are as wide aboard the Tempest as the
 * Cosco, and a deck is five blocks. So below the Cosco's size a few features have an absolute floor, and
 * the plan keeps as many frames in her secondary hull as the Cosco has so that the rooms that need a frame
 * of their own each get one. The nacelle, pylon and bridge-module floors are sizes the Cosco's own length already
 * exceeds, so they leave her unchanged; the neck overlap and the compact plan are not floors, and are what a
 * smaller hull alone asks for. {@link #NONE} switches all of them off: a hull built with {@link #NONE} is the
 * generator exactly as it was before the Tempest, block for block, at the lengths it was valid at (180 to 230,
 * and 520: {@code CoscoOutputPinTest}). At a length where the old plan put two features in one cell, the
 * reservation ledger now refuses the plan and names both.
 *
 * @param minNacelleRadius a nacelle's radius is at least this, so its stairwell has room beside its axis;
 *     0 for no floor
 * @param minPylonThickness a pylon is at least this thick, so its crawlway's flights fit; 0 for no floor
 * @param minFrames the secondary hull has at least this many pressure frames, so engineering, the battle
 *     bridge, the reactor plants and deflector control each stand in a frame of their own
 * @param minBridgeModuleRadius the bridge module's radius is at least this, so the main bridge, its ready room
 *     and conference room, and the stairwells that arrive aft of them all have room; the bridge deck scales
 *     its consoles by the module's size, and a module too small leaves the side rooms no floor
 * @param neckOverlap how many cells deeper the neck's top is driven into the saucer's underside; a smaller saucer's
 *     underside rises so steeply under the neck's lean that the neck would otherwise stop short of its deck by a
 *     shell, shutting the tower's top flight in; 0 for the neck as it was
 * @param compactPlan whether the plan takes the next site that fits where a feature's first site does not:
 *     a nacelle's stairwell in another room when the first would stand across the cross corridor its pylon's
 *     crawlway arrives in, the battle bridge in a frame's first room (reclaiming that frame's stairwell, which
 *     the other frames' stairs and the spine make unneeded) where its frame is too short for both. The
 *     Cosco's frames are long enough that her first sites all fit, and her plan keeps them
 */
public record ScaleTuning(double minNacelleRadius, double minPylonThickness, int minFrames,
        double minBridgeModuleRadius, double neckOverlap, boolean compactPlan) {

    /** The generator as it was: no floors, two frames at least, stairwells at their fixed offsets. */
    public static final ScaleTuning NONE = new ScaleTuning(0.0, 0.0, 2, 0.0, 0.0, false);

    /** The Tempest's: measured in Issue #337's calibration, each the smallest value that cleared its fault. */
    public static final ScaleTuning TEMPEST = new ScaleTuning(10.0, 13.0, 6, 19.0, 4.0, true);

    /**
     * The shortest hull a compact plan holds. Below it the secondary hull is too short for the frames the plan asks
     * of it and the generator used to fail inside an array index; it now says so. Measured: 252 builds, 250 does not.
     */
    public static final int COMPACT_MIN_LENGTH = 252;

    /** Checks the floors are usable. */
    public ScaleTuning {
        if (minNacelleRadius < 0 || minPylonThickness < 0 || minBridgeModuleRadius < 0 || neckOverlap < 0) {
            throw new IllegalArgumentException("a floor is zero or more");
        }
        if (minFrames < 2) {
            throw new IllegalArgumentException("the secondary hull has at least two frames");
        }
    }
}
