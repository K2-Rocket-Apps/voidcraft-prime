package dev.voidcraft.model.tractor;

/**
 * The ten things a tractor group tells its watchers (tractor v2): what the live cinematic and the {@code =}
 * movie cut on. The wire carries the {@link #ordinal()}; add new kinds at the end and bump the packet version.
 */
public enum TractorGroupEventKind {
    /** The lead (or a cold helper) began to boot. {@code durationTicks} is the boot time. */
    BOOT_START,
    /** An emitter began to charge. {@code durationTicks} is the charge time, so a camera knows when it fires. */
    CHARGE_START,
    /** One beam fired and is reaching its hull. */
    LATCH,
    /** A beam's strain passed the warning line (10 of 20): help is being called. */
    STRAIN_WARNING,
    /** A beam broke under strain. */
    SNAP,
    /** Two or more beams fired on the same tick, the group's sync latch. */
    SYNC_LATCH,
    /** A hot beam handed its share to a fresh one and let go. */
    HANDOVER,
    /** An emitter tripped on heat; its beam, if any, ended. */
    TRIP,
    /** The group let go: the crew released, the hull was pushed clear, or the group gave up ("can't hold her"). */
    RELEASE,
    /**
     * A DOCK beam brought her home: she stands at her dock point within its position, attitude and speed limits and
     * the beam holds her there. Told once a docking, on the tick she first does (the clamps' sound, the film's DOCKED
     * shot); a craft that drifts off and comes back on the same link is not told again.
     */
    DOCKED;

    /**
     * The kind with this ordinal, as read off the wire.
     *
     * @param ordinal the wire value
     * @return the kind, or {@code null} when the value names none
     */
    public static TractorGroupEventKind ofOrdinal(int ordinal) {
        TractorGroupEventKind[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }
}
