package dev.voidcraft.domain.ownership;

/**
 * Why an ownership mutation did nothing. The row is unchanged.
 */
public enum OwnershipRefusal {
    NOT_ALLOWED,
    UNKNOWN_PLAYER,
    EXPIRED,
    NOT_GRANTABLE,
    WRONG_SHIP,
    STALE,
    NOT_FOUND,
    ALREADY_MEMBER,
    OWNER_CANNOT_LEAVE,
    FULL,
    ALREADY_OWNED,
    NOT_COMMISSIONABLE,
    ENGINE_MISMATCH,
    TOMBSTONED,
    NO_OWNER
}
