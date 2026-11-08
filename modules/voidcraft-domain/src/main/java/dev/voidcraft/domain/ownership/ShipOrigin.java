package dev.voidcraft.domain.ownership;

/**
 * Why a ship has an ownership row. Durable. {@link #UNKNOWN} is not claimable by a player.
 */
public enum ShipOrigin {
    /** A player assembled this hull, and that assembly was proven. */
    PLAYER_ASSEMBLED,
    /** A permission-level-4 operator assigned the owner. */
    OPERATOR_COMMISSION,
    /** A scenario, a dev spawn, or space content created it. Not commissionable. */
    SYSTEM,
    /** A Fleet Battle created it. Match reset deletes only these rows. */
    MATCH,
    /** Seen in the world with no proof of who made it. Not claimable. */
    UNKNOWN
}
