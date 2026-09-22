package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds Science's own station projection: every installed sensor array's identity and commanded
 * mode, scoped to an observer seated in a role {@code SENSORS}-permitted.
 *
 * <p>Reads the same committed {@link ComponentRegistry} {@link SensorTypes#SENSOR_ARRAY}
 * capability query the sweep itself uses; never steps anything. {@code sensorsPermitted} is
 * supplied by the caller, matching {@link EngineeringStationProjector#project}'s shape.
 */
public final class ScienceStationProjector {

    /**
     * Projects one ship's Science station detail for one observer.
     *
     * @param components the component registry sensor arrays are read from
     * @param ship the ship
     * @param sensorsPermitted whether this observer's seated role is granted the SENSORS domain
     * @return the projection, omitted when not entitled
     */
    public ScienceStationProjection project(
            ComponentRegistry components, ShipKey ship, boolean sensorsPermitted) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ship, "ship");
        if (!sensorsPermitted) {
            return ScienceStationProjection.omitted();
        }
        List<ScienceStationProjection.SensorArrayRow> rows = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, SensorTypes.SENSOR_ARRAY)) {
            if (rows.size() >= ScienceStationProjection.MAX_ROWS) {
                break;
            }
            record.extension()
                    .filter(SensorExtension.class::isInstance)
                    .map(SensorExtension.class::cast)
                    .ifPresent(sensor -> rows.add(new ScienceStationProjection.SensorArrayRow(
                            record.key(), sensor.mode())));
        }
        return new ScienceStationProjection(true, rows);
    }
}
