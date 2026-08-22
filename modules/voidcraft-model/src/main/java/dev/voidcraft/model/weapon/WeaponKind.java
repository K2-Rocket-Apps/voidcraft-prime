package dev.voidcraft.model.weapon;

/** Which of the two weapon families a mount belongs to. */
public enum WeaponKind {
    /** Turreted energy weapon; may aim within its tuning's arc tolerance. */
    BEAM,
    /** Fixed-axis weapon; must fire along the mount's placed forward axis exactly. */
    SPINAL
}
