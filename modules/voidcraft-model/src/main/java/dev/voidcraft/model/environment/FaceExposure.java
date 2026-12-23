package dev.voidcraft.model.environment;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * How squarely each of a ship's six faces meets a source, from the source's direction in her own frame.
 *
 * <p>A face's weight is the cosine between its outward axis and the direction to the source, and zero for a face
 * turned away: a face's area times its weight is the area it shows the source. Turning the ship moves the weight from
 * one face to another. With no direction (a source all around, or none) every face counts a quarter, which is what a
 * convex body shows on average.
 */
public final class FaceExposure {

    /** The weight every face takes when the source has no direction. */
    public static final double UNDIRECTED = 0.25;

    private FaceExposure() {
    }

    /**
     * Each face's weight.
     *
     * @param toward ship-local direction to the source, any length; empty or zero for no direction
     * @return a weight for every face, 0 to 1
     */
    public static Map<ShieldRegion, Double> weights(Optional<ModelVector> toward) {
        Objects.requireNonNull(toward, "toward");
        EnumMap<ShieldRegion, Double> weights = new EnumMap<>(ShieldRegion.class);
        Optional<ModelVector> unit = toward.filter(v -> Double.isFinite(v.length()) && v.length() > 1e-9)
                .map(v -> v.scaled(1.0 / v.length()));
        for (ShieldRegion region : ShieldRegion.values()) {
            if (unit.isEmpty()) {
                weights.put(region, UNDIRECTED);
                continue;
            }
            ModelVector axis = region.outwardAxis();
            ModelVector u = unit.get();
            weights.put(region, Math.max(0.0, axis.x() * u.x() + axis.y() * u.y() + axis.z() * u.z()));
        }
        return weights;
    }

    /**
     * The face that meets the source most squarely.
     *
     * @param weights {@link #weights}
     * @return the face, empty when every weight is zero
     */
    public static Optional<ShieldRegion> sunward(Map<ShieldRegion, Double> weights) {
        ShieldRegion best = null;
        double bestWeight = 0.0;
        for (ShieldRegion region : ShieldRegion.DEFAULT_TIE_ORDER) {
            double w = weights.getOrDefault(region, 0.0);
            if (w > bestWeight + 1e-9) {
                best = region;
                bestWeight = w;
            }
        }
        return Optional.ofNullable(best);
    }
}
