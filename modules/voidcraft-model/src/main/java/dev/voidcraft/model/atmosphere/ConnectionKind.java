package dev.voidcraft.model.atmosphere;

/**
 * What kind of aperture a {@link CompartmentConnection} is.
 *
 * <p>The kind decides who controls conductance: doors are player or bulkhead-controller state,
 * vents are authored and permanent, and breaches are damage-minted and permanent until repaired.
 * Issue #29 owns flow rates per kind; topology owns identity, area, and endpoints.
 */
public enum ConnectionKind {

    /** A controllable seal. Open or closed follows the door cells' state. */
    DOOR,

    /** An authored always-open gas path through otherwise sealed structure. */
    VENT,

    /** A damage opening. Always open until the hull is repaired. */
    BREACH
}
