package dev.voidcraft.model.pointdefense;

/** Why a point-defense mode-change request was refused. */
public enum PointDefenseFaultCode {

    /**
     * The named mount does not exist on this ship, or the request's origin was not trusted.
     *
     * <p>Both cases share this one code, mirroring {@code LauncherFaultCode.LAUNCHER_UNKNOWN}'s and
     * {@code WeaponFaultCode.WEAPON_UNKNOWN}'s identical convention: an untrusted origin and a
     * missing mount are both "there is nothing here this caller may act on," distinguished only by
     * the fault's free-text detail, never by control flow.
     */
    MOUNT_UNKNOWN,

    /**
     * The mount's class cannot run in the requested mode (Issue #271): a light mount has no manual
     * fire control. Distinct from {@link #MOUNT_UNKNOWN} because the mount exists and the crew can
     * still set it to a mode it has.
     */
    MODE_UNSUPPORTED
}
