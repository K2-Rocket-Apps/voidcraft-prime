package dev.voidcraft.model.content;

/**
 * Where a vessel is in its life, as the ledger records it (ADR-0111 D6).
 *
 * <p><b>Written by ordinal, so append-only.</b>
 */
public enum VesselRecordState {

    /** The build was begun: the intent is durable and a ship carrying the vessel's label may exist. */
    SPAWNING,

    /** The build finished: every plan was committed and the ship is the vessel's. */
    STANDING,

    /** An operator despawned it: its ship was deleted, and content will not build it again at this revision. */
    REMOVED
}
