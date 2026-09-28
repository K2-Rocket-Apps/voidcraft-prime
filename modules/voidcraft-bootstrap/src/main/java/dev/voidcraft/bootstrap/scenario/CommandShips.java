package dev.voidcraft.bootstrap.scenario;

/**
 * The ships a player can be given to command alone in {@code sandbox} and {@code fleet} (ADR-0074).
 * A scenario lists the ones it offers, the default first; the picker shows them in that order.
 */
public final class CommandShips {

    /** The Endeavour: the patrol cruiser every console-by-hand scenario was built around. */
    public static final ShipOption ENDEAVOUR = new ShipOption("endeavour", "Endeavour",
            "patrol cruiser, 43 m, one deck: all six consoles on one bridge, a starboard airlock,"
                    + " beam turret, torpedo tube and point defense");

    private CommandShips() {
    }
}
