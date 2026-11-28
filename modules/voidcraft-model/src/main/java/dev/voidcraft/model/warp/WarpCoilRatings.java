package dev.voidcraft.model.warp;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * A warp coil's numbers in each class (Issue #43, ADR-0171 D2), in the model so the server's drive and the block's
 * tooltip read one table.
 */
public final class WarpCoilRatings {

    private WarpCoilRatings() {
    }

    /**
     * One class's numbers.
     *
     * @param chargeWatts what the coil draws while charging the field
     * @param sustainWatts what it draws holding a full field or sustaining the bubble in transit
     * @param speedFactor how fast this class drives a warp, against the standard coil's light-year in 30 s
     */
    public record CoilTuning(int chargeWatts, int sustainWatts, double speedFactor) {
        public CoilTuning {
            if (chargeWatts <= 0 || sustainWatts <= 0 || sustainWatts > chargeWatts || !(speedFactor > 0)) {
                throw new IllegalArgumentException("invalid coil tuning");
            }
        }
    }

    /**
     * @param grade a class
     * @return its numbers: light 50 W (12 W sustained) at 0.7x, standard 100 W (25 W) at 1x, capital 400 W (100 W)
     *     at 1.4x. A ship carries eight or so, so a light drive charges at 400 W, about a fifth of the Endeavour's
     *     capped reactors.
     */
    public static CoilTuning tuningFor(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> new CoilTuning(50, 12, 0.7);
            case STANDARD -> new CoilTuning(100, 25, 1.0);
            case CAPITAL -> new CoilTuning(400, 100, 1.4);
            case SUPERCAPITAL -> new CoilTuning(1_600, 400, 1.7);
            case STRATEGIC -> new CoilTuning(6_400, 1_600, 2.0);
        };
    }
}
