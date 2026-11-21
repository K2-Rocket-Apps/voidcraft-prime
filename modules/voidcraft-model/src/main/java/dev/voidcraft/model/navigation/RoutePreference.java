package dev.voidcraft.model.navigation;

/**
 * What a route is chosen for (ADR-0169 D5). The Helm compares one route of each. <b>Append-only.</b>
 */
public enum RoutePreference {

    /** The least estimated time. */
    FASTEST,

    /** The least exposure to known and suspected hazards and to unsurveyed places, then the least time. */
    SAFEST
}
