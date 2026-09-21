package dev.voidcraft.replication.damage;

import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * One committed hull hit, reduced to what Issue #158's presentation needs: where it really landed,
 * which side of the hull that is, how much it mattered, and which system it hit, if any.
 *
 * <p>Built only from state {@link dev.voidcraft.domain.damage.DamagePipeline} already committed —
 * {@link HullImpactProjector} never guesses a position or invents a system. It never exists for a
 * plan that dirtied no cell, which is what keeps the presentation honest: no summary means no real
 * damage happened, so nothing should be drawn.
 *
 * @param ship the struck ship
 * @param sequence the committing plan's per-ship hit sequence, positive
 * @param struckCell the first ship-local cell the plan actually dirtied — a real destroyed block,
 *     never an interpolated or bounding-box point
 * @param localPoint {@code struckCell}'s ship-local centre, ready for a renderer's frame transform
 * @param region which of the ship's six faces the struck cell is closest to
 * @param mutationUnits the plan's {@code mutationUnits()}, the magnitude a renderer scales by
 * @param residualEnergy the plan's committed residual energy
 * @param affectedSystem the type of the most-damaged component this plan struck, empty when the
 *     plan touched no component
 */
public record HullImpactSummary(
        ShipKey ship,
        long sequence,
        BlockCell struckCell,
        ModelPoint localPoint,
        ShieldRegion region,
        int mutationUnits,
        int residualEnergy,
        Optional<ComponentTypeId> affectedSystem) {

    public HullImpactSummary {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(struckCell, "struckCell");
        Objects.requireNonNull(localPoint, "localPoint");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(affectedSystem, "affectedSystem");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("hull impact sequence must be positive, got " + sequence);
        }
        if (mutationUnits <= 0) {
            throw new IllegalArgumentException(
                    "a hull impact summary requires at least one mutation unit, got " + mutationUnits);
        }
        if (residualEnergy < 0) {
            throw new IllegalArgumentException(
                    "residual energy must not be negative, got " + residualEnergy);
        }
    }
}
