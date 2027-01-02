package dev.voidcraft.engine.material;

import java.util.Objects;

/**
 * Where a block's weight comes from. It is never typed in: it is density times fill times solid share.
 *
 * @param density    of the solid stuff, in kilograms for each cubic metre
 * @param fill       the share of the block's cube that its shape takes up, 0 to 1
 * @param solidShare the share of that shape that is solid stuff and not hollow, 0 to 1
 * @param source     where the density is from
 */
public record Weight(double density, double fill, double solidShare, String source) {

    public Weight {
        Objects.requireNonNull(source, "source");
        if (!(density >= 0.0 && Double.isFinite(density)) || !(fill >= 0.0 && fill <= 1.0)
                || !(solidShare >= 0.0 && solidShare <= 1.0)) {
            throw new IllegalArgumentException("density " + density + ", fill " + fill + ", solid " + solidShare);
        }
        if (source.isBlank()) {
            throw new IllegalArgumentException("a density needs a source");
        }
    }

    /** The weight of one block, rounded to a sixteenth of a kilogram so that sums of weights are exact. */
    public double kilograms() {
        return Math.rint(density * fill * solidShare * 16.0) / 16.0;
    }
}
