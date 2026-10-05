package dev.voidcraft.model.firecontrol;

/**
 * How the mounts of one bank fire are aimed (Issue #272, ADR-0071). Either way the aim is decided on
 * the server; the command carries only which of the two it wants.
 */
public enum AimMode {
    /**
     * At the pressing seat's own designation, where its sensors believe it is. A mount fires only when
     * that point is inside its arc; the rest are refused as not bearing. With nothing designated,
     * nothing fires.
     */
    DESIGNATION,
    /**
     * Along each mount's own facing, whatever is or is not designated: blind fire, the way a single
     * mount's Fire key fires. A launcher still needs a designation, because its round steers by one.
     */
    BORESIGHT,
    /**
     * {@link #DESIGNATION} when the pressing seat holds a designation the server can solve, and
     * {@link #BORESIGHT} when it holds none — decided on the server, from the seat's own designation,
     * at the moment the command is applied. It is what a console's per-bank and per-mount keys send: a
     * gunner with a target fires at it, and one without fires the bank along its facing.
     */
    DESIGNATION_OR_BORESIGHT,
    /**
     * The designation and every other hostile at once (ADR-0093, spread by ADR-0106): the pressing seat's
     * designation and the other contacts that same seat's own sensors hold and rate hostile share the press,
     * every gun that bears on one of them fires at one, spread evenly. Tubes fire only at the designation,
     * because a round steers by a lock. With nothing designated, nothing fires. Appended, so every earlier mode
     * keeps its ordinal on the wire.
     */
    EVERY_HOSTILE,
    /**
     * The designation and every contact the pressing seat tracks (ADR-0106): the seat's own track list, which
     * ENGAGE ALL fills with every contact its rules allow and return fire with the ships shooting at her. Every
     * gun that bears on one of them fires at one, spread evenly; a tube launches at any of them the ship holds a
     * guiding lock on. With nothing designated, nothing fires. Appended.
     */
    TRACKED;

    /**
     * The mode a command is actually planned under.
     *
     * @param targetKnown whether the seat holds a designation the server could solve
     * @return this mode, with {@link #DESIGNATION_OR_BORESIGHT} settled one way or the other
     */
    public AimMode resolve(boolean targetKnown) {
        if (this != DESIGNATION_OR_BORESIGHT) {
            return this;
        }
        return targetKnown ? DESIGNATION : BORESIGHT;
    }
}
