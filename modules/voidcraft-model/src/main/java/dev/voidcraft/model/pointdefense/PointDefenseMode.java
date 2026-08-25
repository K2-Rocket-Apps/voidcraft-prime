package dev.voidcraft.model.pointdefense;

/** How a point-defense mount decides whether to engage a threat. */
public enum PointDefenseMode {

    /** Never engages. */
    OFF,

    /** Engages qualifying threats without an operator order. */
    AUTO,

    /** Engages only when explicitly ordered. */
    MANUAL
}
