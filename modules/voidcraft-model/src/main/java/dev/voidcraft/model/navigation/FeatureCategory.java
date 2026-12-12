package dev.voidcraft.model.navigation;

/**
 * What a charted feature of a destination or lane is (ADR-0169 D3). <b>Append-only</b>: the wire writes the
 * ordinal.
 */
public enum FeatureCategory {

    /** Something that harms a ship that passes: radiation, an ion storm, a flare, a minefield. */
    HAZARD,

    /** Something in the way: a debris field, a closed lane, an interdiction field. May block a route. */
    OBSTACLE,

    /** Something unexplained: a sensor ghost, a current, a signal. */
    ANOMALY
}
