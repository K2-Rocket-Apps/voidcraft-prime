package dev.voidcraft.engine.contact;

/** Where the energy of a crash can go. Every one has a line in the ledger from the first day, at zero until used. */
public enum EnergyLine {
    /** Blocks crushed. */
    CRUSHING,
    /** Blocks torn off. */
    TEARING,
    /** Hulls sliding along each other. */
    RUBBING,
    /** Everything else that becomes warmth, such as a landing foot going down. */
    HEAT,
    /** Paid by a shield. */
    SHIELD,
    /** Paid by polarized plating. */
    POLARIZATION,
    /** Paid by a landing foot or a landing pad. */
    FOOT_OR_PAD,
    /** Carried off by broken ground. */
    BROKEN_GROUND,
    /** Given to water. */
    WATER,
    /** Carried off by broken blocks. */
    DEBRIS
}
