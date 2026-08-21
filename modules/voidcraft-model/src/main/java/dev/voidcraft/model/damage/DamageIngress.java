package dev.voidcraft.model.damage;

/** Where an authoritative damage interaction enters the ship. */
public enum DamageIngress {

    /** A hit arriving from outside the shield field. */
    EXTERNAL,

    /** A committed volatile-material consequence already inside the shield field. */
    INTERNAL_SECONDARY
}
