package dev.voidcraft.model.navigation;

/**
 * Whether a confirmed plan is still true (ADR-0169 D6). <b>Append-only.</b>
 */
public enum PlanStatus {

    /** Every place and lane it names exists and is charted under the current catalog. */
    CURRENT,

    /** A place or lane it names is gone, or no longer charted: it may not be executed. */
    STALE
}
