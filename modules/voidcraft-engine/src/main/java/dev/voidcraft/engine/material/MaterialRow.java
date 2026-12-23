package dev.voidcraft.engine.material;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/**
 * One block kind in one place: how strong it is, how much work it takes to break and what it weighs. Strengths are in
 * pascals and works in joules for one whole block.
 *
 * @param touches false for a block that touches nothing, such as a breach field or a flower
 * @param grip    the friction number
 */
public record MaterialRow(BlockTypeId block, Place place, boolean touches, double staticStrength,
        double impactStrength, double shearStrength, double crushWork, double tearWork, double grip, Weight weight,
        Leftovers leftovers) {

    public MaterialRow {
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(place, "place");
        Objects.requireNonNull(weight, "weight");
        Objects.requireNonNull(leftovers, "leftovers");
        double[] numbers = {staticStrength, impactStrength, shearStrength, crushWork, tearWork, grip};
        for (double number : numbers) {
            if (!(number >= 0.0 && Double.isFinite(number))) {
                throw new IllegalArgumentException(block + " has the number " + number + " in its row");
            }
        }
    }

    public double kilograms() {
        return weight.kilograms();
    }
}
