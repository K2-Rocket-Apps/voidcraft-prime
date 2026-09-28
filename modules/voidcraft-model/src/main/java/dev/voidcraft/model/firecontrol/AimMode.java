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
    BORESIGHT
}
