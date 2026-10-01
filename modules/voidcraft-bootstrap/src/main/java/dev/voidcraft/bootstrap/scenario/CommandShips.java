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

    /**
     * The USS Cosco (Issue #279): the capital flagship, streamed in over about a minute and a half on
     * a live server. She needs a server with room for her — see {@code docs/uss-cosco.md}.
     */
    public static final ShipOption COSCO = new ShipOption("cosco", "USS Cosco",
            "capital flagship, 523 m, 29 decks, 1.18M blocks: two bridges, eight airlocks, turbolifts;"
                    + " minutes to build, needs 6 GB of server heap");

    private CommandShips() {
    }
}
