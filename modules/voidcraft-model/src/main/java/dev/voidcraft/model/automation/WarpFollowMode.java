package dev.voidcraft.model.automation;

/** How a follow through warp goes after her (ADR-0187 D18). Wire order: new values go last. */
public enum WarpFollowMode {
    /** Not chosen yet. */
    NONE,
    /** SLIPSTREAM: catch her in the corridor and break into her bubble. */
    SLIPSTREAM,
    /** INTERCEPT: to the end of her lane, there to take up the pursuit again. */
    INTERCEPT
}
