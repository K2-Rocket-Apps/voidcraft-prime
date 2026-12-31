package dev.voidcraft.model.hull;

/** How a ship advances between server ticks. Coasting still has a trajectory. */
public enum Activity {
    AWAKE, RESTING, STORED, COASTING
}
