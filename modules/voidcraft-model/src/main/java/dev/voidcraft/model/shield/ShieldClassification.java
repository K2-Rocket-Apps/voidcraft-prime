package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * The pure geometric outcome of classifying one impact against a versioned ship frame.
 *
 * @param region the selected face
 * @param localImpact the impact in model space
 * @param localIncoming the incoming vector on ship axes, empty when absent or zero
 * @param localNormal the surface normal on ship axes, empty when absent or zero
 * @param occupancy interior, surface, or exterior
 */
public record ShieldClassification(
        ShieldRegion region,
        ModelPoint localImpact,
        Optional<ModelVector> localIncoming,
        Optional<ModelVector> localNormal,
        ShieldOccupancy occupancy) {

    public ShieldClassification {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localIncoming, "localIncoming");
        Objects.requireNonNull(localNormal, "localNormal");
        Objects.requireNonNull(occupancy, "occupancy");
    }
}
