package dev.voidcraft.adapter.fabric.client.seat.holo;

/**
 * How a hologram's edges are lit this frame (ADR-0134 Amendment 1): how far the model has assembled, where the scan
 * sweep is, and whether a soft glow pass is drawn under each edge. Presentation only; it changes no edge's place.
 *
 * @param revealY the screen row the model has assembled down to: an edge below it is not drawn yet, and one across it
 *     is cut there. {@link Double#POSITIVE_INFINITY} when it is whole
 * @param sweepY the scan sweep's screen row, or {@code NaN} when there is none
 * @param sweepBand how far either side of the sweep an edge is brightened, GUI pixels
 * @param glow whether each edge carries the soft glow pass
 */
record HoloLook(double revealY, double sweepY, double sweepBand, boolean glow) {

    /** Whole, no sweep, no glow: the seat glass's look. */
    static final HoloLook PLAIN = new HoloLook(Double.POSITIVE_INFINITY, Double.NaN, 0.0, false);

    /** @return whether a point at screen row {@code y} has assembled */
    boolean revealed(double y) {
        return y <= revealY;
    }

    /**
     * Draws one edge with this look: cut at the reveal line, brighter by the sweep and at the assembling edge, with
     * its glow pass under it when asked.
     */
    void edge(HudInk ink, double ax, double ay, double bx, double by, int rgb, double strength) {
        if (ay > revealY && by > revealY) {
            return;
        }
        if (ay > revealY || by > revealY) {
            double t = (revealY - ay) / (by - ay);
            if (ay > revealY) {
                ax = ax + (bx - ax) * t;
                ay = revealY;
            } else {
                bx = ax + (bx - ax) * t;
                by = revealY;
            }
        }
        double lit = strength;
        double mid = (ay + by) / 2.0;
        if (!Double.isNaN(sweepY) && sweepBand > 0.0) {
            lit *= 1.0 + 0.9 * Math.max(0.0, 1.0 - Math.abs(mid - sweepY) / sweepBand);
        }
        if (Double.isFinite(revealY)) {
            // The line being printed burns brightest.
            lit *= 1.0 + 1.2 * Math.max(0.0, 1.0 - (revealY - Math.max(ay, by)) / 6.0);
        }
        if (glow) {
            ink.glow(ax, ay, bx, by, rgb, lit);
        }
        ink.line(ax, ay, bx, by, rgb, lit);
    }
}
