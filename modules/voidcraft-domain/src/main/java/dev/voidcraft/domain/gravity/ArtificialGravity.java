package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a ship's artificial gravity reaches (ADR-0079).
 *
 * <p>A point is inside the field when an in-service generator of that ship, served power in the
 * last allocation, is within its tuned radius of it. The answer is read from the component index
 * and the last power allocation when it is asked for; nothing is kept and nothing is scanned. One
 * question costs one pass over that ship's generators, capped at {@value #MAX_GENERATORS_CONSIDERED}.
 */
public final class ArtificialGravity {

    /** The most generators one question looks at; a ship with more is covered by the first ones. */
    public static final int MAX_GENERATORS_CONSIDERED = 256;

    private final ComponentRegistry components;
    private final GravityPowerPort power;

    /**
     * @param components the authoritative component index
     * @param power whether a generator was served watts
     */
    public ArtificialGravity(ComponentRegistry components, GravityPowerPort power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
    }

    /**
     * Whether a generator can project a field at all, before power.
     *
     * @param generator its component
     * @return true while it has integrity and is not knocked out
     */
    public static boolean inService(ComponentRecord generator) {
        return generator.health().isIntact()
                && generator.operatingState() != ComponentOperatingState.DESTROYED
                && generator.operatingState() != ComponentOperatingState.INOPERATIVE;
    }

    /**
     * @param ship a ship
     * @return whether an empty {@link #sourceAt} means that no field is there, not that her power has yet to be
     *     worked out since she was loaded or moved
     */
    public boolean known(ShipKey ship) {
        return power.known(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * The generator whose field holds a ship-local point, the nearest when several do.
     *
     * @param ship the ship
     * @param point a ship-local point
     * @return that generator's key, empty when the point is outside every live field
     */
    public Optional<ComponentKey> sourceAt(ShipKey ship, ModelPoint point) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(point, "point");
        List<ComponentRecord> generators =
                components.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY);
        ComponentKey nearest = null;
        double nearestSquared = Double.POSITIVE_INFINITY;
        int considered = 0;
        for (ComponentRecord generator : generators) {
            if (considered++ >= MAX_GENERATORS_CONSIDERED) {
                break;
            }
            Optional<GravityGeneratorTuning> tuning = GravityGeneratorTypes.tuningOf(generator);
            if (tuning.isEmpty() || !inService(generator)) {
                continue;
            }
            BlockCell cell = generator.placement().cell();
            double dx = point.x() - (cell.x() + 0.5);
            double dy = point.y() - (cell.y() + 0.5);
            double dz = point.z() - (cell.z() + 0.5);
            double squared = dx * dx + dy * dy + dz * dz;
            double radius = tuning.get().radiusBlocks();
            if (squared > radius * radius || squared >= nearestSquared) {
                continue;
            }
            if (!power.powered(ship, generator.key())) {
                continue;
            }
            nearest = generator.key();
            nearestSquared = squared;
        }
        return Optional.ofNullable(nearest);
    }
}
