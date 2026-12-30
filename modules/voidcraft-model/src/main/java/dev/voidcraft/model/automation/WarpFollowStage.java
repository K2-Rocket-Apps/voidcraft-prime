package dev.voidcraft.model.automation;

/**
 * Where a PURSUE or ENGAGE ALL follow through warp stands (ADR-0187 D18). Wire order: new values go last.
 */
public enum WarpFollowStage {
    /** Not following: no target of hers has gone to warp, or the follow is over and she is fought again. */
    NONE,
    /** SLIPSTREAM or INTERCEPT is ordered and her own drive charges for it. */
    ORDERED,
    /** Her drive is ready and waits for Engineering's (or the Captain's) confirmation. */
    CONFIRMING,
    /** Her drive is ready and confirmed, and goes when the target has gone. */
    READY,
    /** In warp after her: in the corridor behind her, or to the end of her lane. */
    IN_WARP,
    /** Broken into her bubble: the fight goes on inside it. */
    IN_HER_BUBBLE,
    /** Out of warp at the end of her lane: she is looked for there. */
    ARRIVED,
    /** Not followed; {@link WarpFollowWhy} says why. */
    ENDED;

    /** @return whether the follow holds the target (not dropped, not counted lost) */
    public boolean holds() {
        return this != NONE && this != ENDED;
    }
}
