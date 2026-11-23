package dev.voidcraft.model.drone;

/**
 * Why the drone system refused or stopped something. Shown on the Damage Control DRONES tab.
 */
public enum DroneFaultCode {
    /** The ship is held by a Fleet Battle match: "DISABLED — FLEET BATTLE" (spec section 13). */
    DRONE_FLEET_BATTLE_DISABLED,
    /** No such drone or bay aboard this ship. */
    UNKNOWN_DRONE,
    /** No such repair task aboard this ship, or it is already taken. */
    TASK_UNAVAILABLE,
    /** The task needs a higher drone class than this one. */
    GRADE_TOO_LOW,
    /** The drone is not docked for an order that needs it docked. */
    NOT_DOCKED,
    /** The drone is not out for an order that needs it out. */
    NOT_AWAY,
    /** The drone is destroyed: "DESTROYED — FABRICATE". */
    DESTROYED,
    /** The drone is adrift and cannot act. */
    ADRIFT,
    /** The drone is too damaged to launch: it needs servicing first. */
    NEEDS_SERVICE,
    /** The battery cannot fly the round trip and keep the reserve. */
    BATTERY_LOW,
    /** The bay has no power for this. */
    NO_POWER,
    /** The bay locker lacks materials for this. */
    MATERIAL_MISSING,
    /** No path to the work, or none yet within the navigation budget. */
    UNREACHABLE,
    /** The bay already holds a live drone, or already runs an order. */
    BAY_BUSY,
    /** The bay cannot hold that class. */
    BAY_TOO_SMALL,
    /** The drone is paused. */
    PAUSED,
    /** The drone is already at full health. */
    NOTHING_TO_SERVICE,
    /** The behaviour or priority settings asked for are out of range. */
    INVALID_SETTINGS,
    /** Clear the launch corridor, then retry. */
    BAY_OBSTRUCTED,
    /** Restore missing or damaged hatch leaves or cradle. */
    BAY_DAMAGED,
    /** Seal the opposite hatch and wait for equalisation. */
    BAY_INTERLOCK
}
