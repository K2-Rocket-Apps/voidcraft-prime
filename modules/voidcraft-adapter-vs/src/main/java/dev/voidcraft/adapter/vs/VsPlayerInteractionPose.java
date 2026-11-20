package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/** Server-validated local feet for station reach; a held player without them must fail closed. */
public record VsPlayerInteractionPose(boolean held, Optional<ModelPoint> feet) {

    public static final VsPlayerInteractionPose WORLD = new VsPlayerInteractionPose(false, Optional.empty());
    public static final VsPlayerInteractionPose UNAVAILABLE = new VsPlayerInteractionPose(true, Optional.empty());

    public VsPlayerInteractionPose {
        Objects.requireNonNull(feet, "feet");
        if (!held && feet.isPresent()) {
            throw new IllegalArgumentException("local feet require a hold");
        }
    }

    /** The current-transform world conversion is permitted only for a player outside a local hold. */
    public Optional<ModelPoint> resolve(Supplier<ModelPoint> fromWorld) {
        return held ? feet : Optional.of(fromWorld.get());
    }

    /** Minecraft's late use check, measured from validated local feet for a held player. */
    public double useDistanceSquared(ModelPoint target, DoubleSupplier ordinaryDistance) {
        if (!held) {
            return ordinaryDistance.getAsDouble();
        }
        if (feet.isEmpty()) {
            return Double.POSITIVE_INFINITY;
        }
        var difference = feet.get().minus(target);
        return difference.dot(difference);
    }
}
