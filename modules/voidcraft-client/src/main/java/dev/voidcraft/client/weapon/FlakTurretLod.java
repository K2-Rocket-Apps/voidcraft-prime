package dev.voidcraft.client.weapon;

import java.util.Objects;

/**
 * How much of a flak turret is drawn at a distance (Issue #716, Stage 7). A turret near the camera gets every
 * part: trunnion cheeks, the capacitor strip, the heat at each muzzle and the full layered muzzle flash with its
 * smoke. Farther out the small parts go first; the housing, the barrels and the bright core of a muzzle flash are
 * always drawn, so a firing turret still reads as firing from across a fight. The player's graphics quality
 * pulls each band in: a low preset drops detail at half the distance a high one does.
 *
 * <p>Pure arithmetic, so the bands are pinned by a unit test rather than by eye.
 */
public enum FlakTurretLod {
    /** Every part. */
    NEAR,
    /** No muzzle smoke, petals or side jets; the cheeks and glows stay. */
    MID,
    /** Housing, barrels and the flash's core only. */
    FAR;

    /** Inside this at high quality, every part is drawn. */
    public static final double NEAR_METRES = 32.0;

    /** Inside this at high quality, the mid detail is drawn; beyond it, the far. */
    public static final double MID_METRES = 96.0;

    /**
     * How far a flak turret is drawn at all, in blocks. Minecraft's default for a block entity is 64, which loses a
     * capital turret on a hull long before the hull itself is out of sight.
     */
    public static final int VIEW_BLOCKS = 256;

    /**
     * @param metres the turret's distance from the camera
     * @param quality the player's flak quality
     * @return the detail it is drawn at
     */
    public static FlakTurretLod of(double metres, FlakBurstPlan.Quality quality) {
        Objects.requireNonNull(quality, "quality");
        double reach = switch (quality) {
            case LOW -> 0.5;
            case MEDIUM -> 0.75;
            case HIGH -> 1.0;
        };
        if (!(metres >= 0.0)) {
            return NEAR;
        }
        return metres < NEAR_METRES * reach ? NEAR : metres < MID_METRES * reach ? MID : FAR;
    }

    /** @return whether the trunnion cheeks either side of the barrels are drawn */
    public boolean drawsCheeks() {
        return this != FAR;
    }

    /** @return whether the capacitor strip and the barrels' heat glow are drawn */
    public boolean drawsGlow() {
        return this != FAR;
    }

    /** @return whether a muzzle flash's petals, side jets and smoke are drawn, not only its core */
    public boolean drawsFlashDetail() {
        return this == NEAR;
    }
}
