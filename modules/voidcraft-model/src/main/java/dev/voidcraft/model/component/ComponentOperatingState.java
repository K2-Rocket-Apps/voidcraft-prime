package dev.voidcraft.model.component;

/**
 * Whether a component can currently do the work its type describes.
 *
 * <p>Health and operating state are not the same number. A healthy component can be
 * {@link #INOPERATIVE} because a later power or control issue took it offline, and a
 * {@link #DEGRADED} component still has integrity left. {@link #DESTROYED} is the terminal
 * physical state and requires zero remaining health; the registry refuses the other combinations
 * at construction so a caller cannot record a destroyed component that still has hit points, or
 * an operational one that has none.
 */
public enum ComponentOperatingState {

    /** The component can perform its function at full declared capability. */
    OPERATIONAL,

    /** The component can perform its function at reduced capability. */
    DEGRADED,

    /** The component still exists but cannot perform its function. */
    INOPERATIVE,

    /** The component has been physically destroyed and must have zero remaining health. */
    DESTROYED,

    /** Intact or worn equipment on a section severed from the primary hull. */
    DISCONNECTED;

    /** Mechanically offline, as distinct from destruction or temporary power starvation. */
    public boolean inoperative() {
        return this == INOPERATIVE || this == DISCONNECTED;
    }
}
