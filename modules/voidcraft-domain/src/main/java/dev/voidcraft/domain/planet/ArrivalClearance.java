package dev.voidcraft.domain.planet;

import java.util.ArrayList;
import java.util.List;

/**
 * Issue #41, ADR-0170 D5: the arrival obstruction walk. A crossing never clears, generates or overwrites terrain or
 * content. Blocks stand only inside a dimension's build band, so an arrival box that overlaps the band is walked out
 * of it vertically, to the nearer side, with a margin; then upward (away from the band) in steps until no other hull
 * occupies it. The caller tests each candidate against the live ships; this class only orders the candidates. Pure.
 */
public final class ArrivalClearance {
    /** Metres kept between an arrival and the build band. */
    public static final double MARGIN = 16;
    /** Metres between successive candidates once out of the band. */
    public static final double STEP = 32;
    /** Candidates tried before the arrival is refused as obstructed. */
    public static final int MAX_CANDIDATES = 16;

    private ArrivalClearance() { }

    /**
     * Vertical offsets to try, in order, for a box spanning {@code [minY, maxY]} in a dimension whose blocks may
     * stand in {@code [bandMin, bandMax + 1)}. The first is the least move that leaves the band (zero when the box
     * is already clear of it); each later one steps a further {@link #STEP} metres away from the band.
     */
    public static List<Double> candidates(double minY, double maxY, double bandMin, double bandMax) {
        if (!Double.isFinite(minY) || !Double.isFinite(maxY) || minY > maxY || !Double.isFinite(bandMin)
                || !Double.isFinite(bandMax) || bandMin > bandMax) {
            throw new IllegalArgumentException("invalid arrival box or build band");
        }
        double top = bandMax + 1;
        double first;
        double direction;
        if (maxY < bandMin || minY >= top) {
            first = 0;
            direction = minY >= top ? 1 : -1;
        } else {
            double up = top + MARGIN - minY;
            double down = bandMin - MARGIN - maxY;
            if (up <= -down) { first = up; direction = 1; } else { first = down; direction = -1; }
        }
        List<Double> out = new ArrayList<>(MAX_CANDIDATES);
        for (int i = 0; i < MAX_CANDIDATES; i++) {
            out.add(first + direction * STEP * i);
        }
        return List.copyOf(out);
    }
}
