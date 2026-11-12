package dev.voidcraft.model.appearance;

/** What happened at one selected cell when a request reached it. */
public enum CellOutcome {
    /** Its appearance changed. */
    CHANGED,
    /** It already looked as asked, so nothing was done. */
    UNCHANGED,
    /** It was empty, or a block that is not drawn as a model (fluids, chests, invisible blocks). */
    UNSUPPORTED,
    /** It did not pass the request's filter. */
    FILTERED,
    /** The player may not change it: spawn protection, the world border, or a match holding it. */
    REFUSED,
    /** Its chunk was not loaded, so it was left alone. */
    UNLOADED
}
