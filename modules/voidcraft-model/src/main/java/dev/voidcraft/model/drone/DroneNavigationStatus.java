package dev.voidcraft.model.drone;

/** Navigation progress is separate from an airframe fault: a pending search is not a failed mission. */
public enum DroneNavigationStatus {
    IDLE,
    PLANNING,
    FLYING,
    RETURNING,
    WAITING_AIRSPACE,
    WAITING_BUDGET,
    REPLANNING,
    WAITING_TRAFFIC,
    START_BLOCKED,
    NO_WORK_POSITION,
    NO_ROUTE,
    SEARCH_LIMIT,
    WAIT_TIMEOUT
}
