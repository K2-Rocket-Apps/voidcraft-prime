package dev.voidcraft.model.combat;

/** How one piece of equipment is lost to the fight. */
public enum EquipmentLoss {

    /** Its component is destroyed. */
    DESTROYED,

    /** Its component's health reached zero without its block going. */
    INOPERATIVE,

    /** Its block is gone and its component with it. */
    REMOVED,

    /** It is intact, but no network that could power it delivers any power. */
    UNPOWERED,

    /** A launcher, intact, with no intact magazine feeding it a round its class can fire. */
    NO_MAGAZINE
}
