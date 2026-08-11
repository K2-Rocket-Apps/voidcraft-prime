// Fixture source for the ADR-0002 boundary rule prototype. These files are
// never compiled and are not Voidcraft gameplay code. Only package names,
// import statements, and qualified references carry meaning here.
package dev.voidcraft.model;

/**
 * Illustrative value type: a server-lifetime ship handle plus the epoch that
 * every cross-thread frame must echo.
 */
public record ShipRuntimeId(long value, long epoch) {

    public ShipRuntimeId {
        if (value <= 0L) {
            throw new IllegalArgumentException("ship runtime id must be positive");
        }
    }
}
