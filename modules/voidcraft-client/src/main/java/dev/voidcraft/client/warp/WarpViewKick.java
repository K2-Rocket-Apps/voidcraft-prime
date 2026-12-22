package dev.voidcraft.client.warp;

/** What the warp does to the field of view (Boreshot), inside the player's own FOV Effects setting. */
public final class WarpViewKick {

    /** The field of view is never taken outside this, degrees. */
    static final double NARROWEST = 5;
    static final double WIDEST = 160;

    private WarpViewKick() {
    }

    /**
     * @param degrees the field of view the game chose
     * @param kick {@link WarpConductor.Frame#viewKick}
     * @param effectScale the player's FOV Effects setting, 0 to 1
     * @return the field of view to draw with; exactly {@code degrees} when there is no kick
     */
    public static double apply(double degrees, double kick, double effectScale) {
        double factor = 1 + kick * Math.max(0, Math.min(1, effectScale));
        if (factor == 1 || !Double.isFinite(factor)) {
            return degrees;
        }
        return Math.max(NARROWEST, Math.min(WIDEST, degrees * factor));
    }
}
