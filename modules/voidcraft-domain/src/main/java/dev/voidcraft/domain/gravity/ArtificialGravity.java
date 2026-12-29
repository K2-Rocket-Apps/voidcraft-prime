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
            double squared = reachSquared(generator, point);
            if (Double.isNaN(squared) || squared >= nearestSquared) {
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

    /**
     * Whether a field would reach a point but for power that is not known yet: no power solve has read her topology
     * since her last lifecycle fence ({@link GravityPowerPort#knows}), and a generator in service has the point inside
     * its radius. A held crew member is not let go for it (seen live 2026-12-28: the warp's move of her let go of a
     * player in mid-jump on her roof, who rose off her and was lost); nobody is newly caught by it either.
     *
     * @param ship the ship
     * @param point a ship-local point
     * @return true when only unknown power stands between the point and a field
     */
    public boolean awaitingPower(ShipKey ship, ModelPoint point) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(point, "point");
        if (power.knows(ship)) {
            return false;
        }
        int considered = 0;
        for (ComponentRecord generator : components.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY)) {
            if (considered++ >= MAX_GENERATORS_CONSIDERED) {
                break;
            }
            if (!Double.isNaN(reachSquared(generator, point))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param ship the ship
     * @return why her power is not known, in words; "known" when it is ({@link GravityPowerPort#unknownBecause})
     */
    public String powerUnknownBecause(ShipKey ship) {
        return power.unknownBecause(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * The one test of whether a generator's field, powered, would reach a point: its tuning, its being in service, and
     * its radius. {@link #sourceAt} and {@link #awaitingPower} both ask it, so a change to what a field reaches is a
     * change to both (final review 2, finding 8).
     *
     * @return the squared distance from the generator's centre to the point when it is in reach; NaN when it is not
     */
    private static double reachSquared(ComponentRecord generator, ModelPoint point) {
        Optional<GravityGeneratorTuning> tuning = GravityGeneratorTypes.tuningOf(generator);
        if (tuning.isEmpty() || !inService(generator)) {
            return Double.NaN;
        }
        BlockCell cell = generator.placement().cell();
        double dx = point.x() - (cell.x() + 0.5);
        double dy = point.y() - (cell.y() + 0.5);
        double dz = point.z() - (cell.z() + 0.5);
        double squared = dx * dx + dy * dy + dz * dz;
        double radius = tuning.get().radiusBlocks();
        return squared > radius * radius ? Double.NaN : squared;
    }
}
