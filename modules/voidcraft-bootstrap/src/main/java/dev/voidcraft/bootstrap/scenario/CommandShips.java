package dev.voidcraft.bootstrap.scenario;

/**
 * The ships a player can be given to command alone in {@code sandbox} and {@code fleet} (ADR-0074).
 * A scenario lists the ones it offers, the default first; the picker shows them in that order.
 */
public final class CommandShips {

    /** The Endeavour: the patrol cruiser every console-by-hand scenario was built around. */
    public static final ShipOption ENDEAVOUR = new ShipOption("endeavour", "Endeavour",
            "patrol cruiser, 43 m, one deck: all six consoles on one bridge, a starboard airlock,"
                    + " beam turret, light phaser banks, light tractor, torpedo tube and point defense");

    /**
     * Endeavour 2: the Endeavour's hull, consoles and layout block for block, with every block that has
     * a capital twin refitted to CAPITAL. See {@link EndeavourTwoHull}.
     */
    public static final ShipOption ENDEAVOUR_2 = new ShipOption("endeavour2", "Endeavour 2",
            "the Endeavour, full capital refit: same 43 m hull and bridge, every weapon, engine, shield, reactor"
                    + " and system CAPITAL; heavy torpedo tube, capital phasers, beam, PD, tractor and hull plate");

    /**
     * Endeavour 3: the Endeavour hull and layout with all graded components refitted to STANDARD.
     * See {@link EndeavourThreeHull}.
     */
    public static final ShipOption ENDEAVOUR_3 = new ShipOption("endeavour3", "Endeavour 3",
            "the Endeavour, full STANDARD refit: same 43 m hull and bridge; weapons, engines, shields,"
                    + " reactors, transporter and systems STANDARD throughout");

    /**
     * The USS Strake: an original ~10k-block STANDARD-class blade escort between the Endeavour and
     * the capital hulls. See {@code docs/uss-strake.md}.
     */
    public static final ShipOption STRAKE = new ShipOption("strake", "USS Strake",
            "blade escort, ~99 m, spear nose, swept wings ending in blade nacelles, ~10.8k blocks: full bridge,"
                    + " STANDARD phasers and tractor, airlock — not a Cosco/Tempest profile");

    /**
     * The USS Cosco (Issue #279): the capital flagship, streamed in over about a minute and a half on
     * a live server. She needs a server with room for her — see {@code docs/uss-cosco.md}.
     */
    public static final ShipOption COSCO = new ShipOption("cosco", "USS Cosco",
            "capital flagship, 523 m, 29 decks, 1.18M blocks: two bridges, eight airlocks, turbolifts;"
                    + " minutes to build, needs 6 GB of server heap");

    /**
     * The USS Tempest (Issue #337): the Cosco's sister at about a fifth of her blocks, with the same
     * silhouette and the same capital systems. See {@code docs/uss-tempest.md}.
     */
    public static final ShipOption TEMPEST = new ShipOption("tempest", "USS Tempest",
            "capital sister ship, 259 m, 15 decks, 244,000 blocks: two bridges, eight airlocks, turbolifts;"
                    + " a fifth of the Cosco's size");

    /**
     * The USS Bastion: a 190 m wedge-hulled capital assault warship — 196 capital weapon mounts, 48 capital
     * shield emitters, 24 hull-field emitters, 288 heavy torpedoes. See {@code docs/uss-bastion.md}.
     */
    public static final ShipOption BASTION = new ShipOption("bastion", "USS Bastion",
            "capital assault warship, 190 m wedge, 6 decks, ~190k blocks: 4 spinals, 24 beams, 96 phasers,"
                    + " 24 heavy tubes, 48 PD, 48 shields, cloak, tractors; built for speed");

    /** Four-deck STANDARD cruiser with layered defenses. */
    public static final ShipOption HORIZON = new ShipOption("horizon", "USS Horizon",
            "four-deck STANDARD cruiser: twin nacelles, 8 shields, 12 hull-field emitters,"
                    + " phasers, beams, torpedoes and Nullstar");

    private CommandShips() {
    }
}
