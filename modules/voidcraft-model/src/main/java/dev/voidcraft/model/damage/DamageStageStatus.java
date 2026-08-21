package dev.voidcraft.model.damage;

/** Diagnostic outcome of one named damage stage. */
public enum DamageStageStatus {
    RESOLVED,
    COMMITTED,
    SKIPPED,
    DEFERRED,
    REFUSED
}
