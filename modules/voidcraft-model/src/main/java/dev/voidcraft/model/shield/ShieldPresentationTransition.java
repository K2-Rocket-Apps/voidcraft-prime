package dev.voidcraft.model.shield;

/**
 * Why a {@code ShieldImpactPacket} was sent: an ordinary committed impact, or one of the two
 * standing-state transitions Issue #151 puts on the wire so a client never infers them.
 *
 * <p>{@link #IMPACT} carries the existing severity/collapsed shape unchanged — a hit resolved
 * against a region, including one that collapses it. {@link #RECOVERY} and the overload pair name
 * a region-level transition that is not itself an impact: the struck region's {@code severity} and
 * {@code collapsed} fields on that packet are not meaningful and a receiver must not read them.
 */
public enum ShieldPresentationTransition {

    /** An ordinary committed impact: severity and collapsed carry their usual meaning. */
    IMPACT,

    /** A collapsed region's {@code recoveryTicksRemaining} reached zero and it came back up. */
    RECOVERY,

    /** The region's committed alarm state entered sustained load: heat or overcharge stress. */
    OVERLOAD_ENGAGED,

    /** The region's committed alarm state left sustained load. */
    OVERLOAD_CLEARED
}
