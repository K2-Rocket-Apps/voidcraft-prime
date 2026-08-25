package dev.voidcraft.model.atmosphere;

/** Hook kinds a future player or NPC damage-control dispatcher can consume unchanged. */
public enum DamageControlTaskKind {
    SEAL_BREACH,
    ISOLATE_PRESSURE_PATH,
    CLEAR_BULKHEAD,
    RESTORE_BULKHEAD_POWER,
    REPAIR_BULKHEAD
}
