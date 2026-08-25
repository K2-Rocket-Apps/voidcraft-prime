package dev.voidcraft.model.atmosphere;

/** Why decompression effects refused to run for a ship this tick. */
public enum DecompressionDegradeReason {
    NONE,
    NO_TOPOLOGY,
    OWNERSHIP_INVALID,
    TOPOLOGY_DIRTY,
    STALE_TOPOLOGY_VERSION,
    ATMOSPHERE_UNAVAILABLE,
    ATMOSPHERE_DEGRADED,
    STALE_ATMOSPHERE_VERSION,
    FRAME_UNAVAILABLE
}
