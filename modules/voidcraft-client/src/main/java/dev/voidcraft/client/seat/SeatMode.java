package dev.voidcraft.client.seat;

/**
 * Which system a seated pilot has in focus (ADR-0125 D6). A focus changes only the lower panels, the panel cursor's
 * actions and a few contextual keys: flight, weapons, targeting and the canopy overlay stay live in every mode,
 * which is what keeps a solo pilot's combat awareness while they work another system.
 */
public enum SeatMode {
    /** Autopilot, navigation target, kinematics. */
    FLIGHT,
    /** Banks, mounts, magazines, point defence, tractor. */
    COMBAT,
    /** Power pips, reactors, breakers, shield allocation. */
    POWER,
    /** Sensor mode, EWAR, scan progress. */
    SENSORS,
    /** Condition, damage control tasks, doors and the airlock. */
    SYSTEMS;

    /**
     * @param slot a hotbar key's index, 0 for the "1" key
     * @return the mode that key selects, or this mode when the key selects none
     */
    public SeatMode orSlot(int slot) {
        SeatMode[] modes = values();
        return slot >= 0 && slot < modes.length ? modes[slot] : this;
    }
}
