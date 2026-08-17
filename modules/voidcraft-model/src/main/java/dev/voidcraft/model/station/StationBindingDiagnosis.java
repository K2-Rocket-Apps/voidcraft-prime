package dev.voidcraft.model.station;

/**
 * Why a physical console block did or did not end up bound to a station.
 *
 * <p>Every value here is a distinct, actionable cause. A console that binds nothing is otherwise
 * indistinguishable from a console that is working: it renders, it ticks, and right-clicking it
 * does nothing at all. That is the shape the first live run of the Helm console had, and the
 * absent diagnosis is why it took a code read rather than a log line to find.
 */
public enum StationBindingDiagnosis {

    /** A station was bound to this cell by this call. */
    BOUND(true),

    /**
     * A station of the right role was already bound here, and was adopted.
     *
     * <p>The ordinary steady state: a console binds once and reports this on every tick after.
     */
    ALREADY_BOUND(true),

    /**
     * No active ship owns the block at this cell.
     *
     * <p>Either the console is standing in the ordinary world rather than on a ship, or the ship
     * it is on is not {@code ACTIVE} yet — a ship is discovered a tick or more before it is
     * promoted, so this is the normal answer for the first ticks after an assembly.
     */
    NO_OWNING_SHIP(false),

    /**
     * The owning ship's frame could not be read this tick, so its placement is unknown.
     *
     * <p>Transient by nature: an unloaded, quiescing, or scale-refused ship reports this.
     */
    SHIP_FRAME_UNAVAILABLE(false),

    /**
     * The cell already carries a station this console is not: a different role, or a stale binding
     * from a console that was replaced without unbinding.
     */
    STATION_CELL_CONFLICT(false);

    private final boolean bound;

    StationBindingDiagnosis(boolean bound) {
        this.bound = bound;
    }

    /**
     * Whether this diagnosis leaves the console bound to a station.
     *
     * @return true for {@link #BOUND} and {@link #ALREADY_BOUND}
     */
    public boolean isBound() {
        return bound;
    }
}
