package dev.voidcraft.model.navigation;

/**
 * Where a destination sits in the Helm's hierarchy (Issue #42, ADR-0169 D1): Galaxy, then Region or Sector, then
 * Star System, then Planet or Moon, then Orbit, then Surface Target.
 *
 * <p><b>Append-only.</b> The navigation save and the Helm map's wire format write the ordinal.
 */
public enum DestinationTier {

    /** The root of a chart: a galaxy. Browsed, never flown to. */
    GALAXY,

    /** A region or sector of a galaxy, which may hold further sectors. Browsed, never flown to. */
    REGION,

    /** A star system: one celestial registry system. The tier warp lanes join. */
    SYSTEM,

    /** A planet or a moon: one celestial registry body. A moon's parent is its planet. */
    BODY,

    /** An orbit band of one body (ADR-0163 D3): upper or low orbit. */
    ORBIT,

    /** A named place on a body's surface chart (ADR-0163 D1): a face and a chart position. */
    SURFACE_TARGET;

    /**
     * @return whether a route may end here; a galaxy and a region are containers, not places
     */
    public boolean routable() {
        return this != GALAXY && this != REGION;
    }

    /**
     * Whether a destination of this tier may sit directly under one of {@code parent}'s.
     *
     * @param parent the parent's tier
     * @return whether the nesting is one the hierarchy allows
     */
    public boolean mayNestUnder(DestinationTier parent) {
        return switch (this) {
            case GALAXY -> false;
            case REGION -> parent == GALAXY || parent == REGION;
            case SYSTEM -> parent == REGION;
            case BODY -> parent == SYSTEM || parent == BODY;
            case ORBIT -> parent == BODY;
            case SURFACE_TARGET -> parent == ORBIT;
        };
    }
}
