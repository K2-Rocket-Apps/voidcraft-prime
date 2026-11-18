package dev.voidcraft.domain.projectile;

/**
 * What burst a flak shell (Issue #716). Carried on {@link FlakBurstEvent} so presentation and tests can
 * tell a contact burst from a proximity or timed airburst; it decides nothing.
 */
public enum FlakFuseTrigger {
    /** The shell met a solid hull cell. */
    CONTACT_HULL,
    /** The shell met a holding shield face. */
    CONTACT_FIELD,
    /** The shell met a loaded world block. */
    CONTACT_WORLD,
    /** A foreign hull cell came within the class's proximity radius. */
    PROXIMITY,
    /** The shell reached its server-set fuse distance ({@code FuseKind.TIMED}). */
    TIMED
}
