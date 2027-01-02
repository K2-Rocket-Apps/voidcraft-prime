package dev.voidcraft.client.profile;

/** The pieces of the overlay a player can show or hide, top to bottom. */
public enum OverlayPart {
    /** Ticks per second and the last tick's milliseconds. */
    RATE,
    /** The 50 ms budget split into Minecraft, Voidcraft, other and free. */
    BUDGET,
    /** Recent ticks, raw. */
    GRAPH,
    /** The costliest Voidcraft systems. */
    SYSTEMS,
    /** The costliest ships. */
    SHIPS,
    /** Percentiles, late ticks, CPU and GC. */
    STATS
}
