package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds Damage Control's own station projection: every open hazard-suppression and repair task,
 * scoped to an observer seated in a role {@code DAMAGE_CONTROL}-permitted.
 *
 * <p>Reads the same committed {@link HazardShipView} and {@link RepairSystem} task lists {@code
 * BridgeAlertSystem}'s own atmosphere entries and {@code DecompressionProjector} already read;
 * never steps either system. Maps each {@link DamageControlTask} through the identical {@link
 * DamageControlTaskProjection} construction {@code DecompressionProjector} uses, rather than a
 * second shape for the same model. {@code damageControlPermitted} is supplied by the caller,
 * matching {@link EngineeringStationProjector#project}'s shape.
 */
public final class DamageControlStationProjector {

    /**
     * Projects one ship's Damage Control station detail for one observer.
     *
     * @param hazards the authoritative hazard system
     * @param repairs the authoritative repair system
     * @param ship the ship
     * @param damageControlPermitted whether this observer's seated role is granted the
     *     DAMAGE_CONTROL domain
     * @return the projection, omitted when not entitled
     */
    public DamageControlStationProjection project(
            HazardSystem hazards, RepairSystem repairs, ShipKey ship, boolean damageControlPermitted) {
        Objects.requireNonNull(hazards, "hazards");
        Objects.requireNonNull(repairs, "repairs");
        Objects.requireNonNull(ship, "ship");
        if (!damageControlPermitted) {
            return DamageControlStationProjection.omitted();
        }
        List<DamageControlTask> merged = new ArrayList<>();
        hazards.last(ship).ifPresent(view -> merged.addAll(view.tasks()));
        merged.addAll(repairs.damageControlTasks(ship));
        List<DamageControlTaskProjection> rows = new ArrayList<>();
        for (DamageControlTask task : merged) {
            if (rows.size() >= DamageControlStationProjection.MAX_TASKS) {
                break;
            }
            rows.add(new DamageControlTaskProjection(
                    task.kind().name(),
                    task.cell().x(),
                    task.cell().y(),
                    task.cell().z(),
                    task.severity(),
                    task.context().causeRef(),
                    task.context().affectedSystems(),
                    task.context().prerequisites(),
                    task.context().equipment(),
                    task.context().accessibility().name(),
                    task.context().recommendedAction()));
        }
        return new DamageControlStationProjection(true, rows);
    }
}
