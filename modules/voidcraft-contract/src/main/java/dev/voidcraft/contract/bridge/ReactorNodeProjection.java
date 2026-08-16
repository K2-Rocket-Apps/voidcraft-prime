package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * One reactor's detail, as an Engineering-permitted crew member sees it.
 *
 * <p>Node-level detail — unlike {@link dev.voidcraft.contract.power.ReactorShipProjection}'s
 * ship-wide aggregate — because this is what Engineering's own console shows, not what a generic
 * ally sees. {@code heatPermille}/{@code coolantPermille} are the node's stock against its own
 * profile's thresholds/maximum, so a console can draw a bar without carrying the profile itself.
 *
 * @param node the reactor's power-node identity
 * @param mode the operating mode
 * @param ceilingWatts ramped output ceiling
 * @param targetWatts commanded output target, or {@link dev.voidcraft.model.power.ReactorState#TARGET_AUTO}
 * @param utilizedWatts watts of this reactor's output the allocation actually used
 * @param requestedWatts the resolved output request this tick ramped toward
 * @param heatPermille stored heat against the damage threshold, 0..1000+
 * @param coolantPermille stored coolant against maximum, 0..1000
 * @param alarmLevel the severity of the post-tick state
 * @param alarmCause the dominant condition behind the alarm
 */
public record ReactorNodeProjection(
        PowerNodeId node,
        ReactorMode mode,
        int ceilingWatts,
        int targetWatts,
        int utilizedWatts,
        int requestedWatts,
        int heatPermille,
        int coolantPermille,
        ThermalAlarmLevel alarmLevel,
        ReactorAlarmCause alarmCause) {

    public ReactorNodeProjection {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (ceilingWatts < 0 || utilizedWatts < 0 || requestedWatts < 0) {
            throw new IllegalArgumentException("watts must not be negative");
        }
        if (coolantPermille < 0) {
            throw new IllegalArgumentException("coolant permille must not be negative");
        }
    }
}
