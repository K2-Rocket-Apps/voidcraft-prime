package dev.voidcraft.model.navigation;

/**
 * Why a route query has no route (ADR-0169 D5). <b>Append-only</b>: the wire writes the ordinal.
 *
 * <p>A destination that does not exist and one the ship has not charted are one code, {@link #UNKNOWN_DESTINATION}:
 * telling them apart would tell a client that an uncharted place exists.
 */
public enum RouteFault {

    /** The ship's position is not anywhere the charts can route from: not in a known system or surface world. */
    NO_ORIGIN,

    /** No such destination, or not one this ship has charted, or a galaxy or region, which is not a place. */
    UNKNOWN_DESTINATION,

    /** Charted, but no charted route reaches it: disconnected, or every way is blocked by a known obstacle. */
    NO_ROUTE,

    /** The search reached its bound before finding a route; the charts are larger than the planner's budget. */
    SEARCH_LIMIT,

    /** The ship is already there. */
    ALREADY_THERE,

    /**
     * Charted, and a charted way reaches it, but every such way crosses a lane that needs a drive the ship has no
     * working core for (ADR-0194: the lane to Andromeda needs Transwarp). Told only once the far end is charted, so
     * it names nothing she does not already know.
     */
    NEEDS_TRANSWARP
}
