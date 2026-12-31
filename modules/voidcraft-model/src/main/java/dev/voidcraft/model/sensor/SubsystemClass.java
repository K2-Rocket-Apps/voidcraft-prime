package dev.voidcraft.model.sensor;

/**
 * What a discovered component is, coarsely enough to disclose.
 *
 * <p>A deep scan tells an observer that a target carries a shield emitter, not that it carries
 * {@code voidcraft:shield/emitter} revision 7. The distinction matters twice over: the class is
 * what a Science console can actually draw, and the registered type id is a detail of the server's
 * own catalog that would leak the installed content set of a server to any client that got a
 * contact.
 *
 * <p>The ordinal is what travels, so the order of these constants is a wire format. New classes are
 * appended; none is ever reordered or removed. {@link #OTHER} is the reason that is safe — a
 * component whose type this enum does not name is disclosed as something rather than silently
 * dropped, because "there is a component here I cannot classify" is real intelligence and hiding it
 * would make the inventory disagree with the health and cell lists beside it.
 */
public enum SubsystemClass {

    /** A component whose registered type this vocabulary does not name. */
    OTHER,

    /** A weapon mount. */
    WEAPON,

    /** A guided-weapon launcher or its magazine. */
    LAUNCHER,

    /** A point-defense mount. */
    POINT_DEFENSE,

    /** A shield emitter. */
    SHIELD_EMITTER,

    /** A propulsion actuator: a main engine or a maneuvering thruster. */
    PROPULSION,

    /** Distribution, switching or another unspecialized power node. */
    POWER,

    /** A sensor array. */
    SENSOR,

    /** A life-support unit. */
    LIFE_SUPPORT,

    /** A pressure or blast door. */
    DOOR,

    /** An electronic-warfare emitter: a jammer array or a decoy launcher. */
    EWAR,

    /** A generating node, including a reactor. */
    POWER_PLANT,

    /** Stored charge, separately targetable from generation. */
    POWER_STORAGE
}
