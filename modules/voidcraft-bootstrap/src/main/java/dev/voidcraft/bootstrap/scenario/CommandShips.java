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
     * USS Endeavour 4: the Endeavour hull and layout with every graded system refitted to SUPERCAPITAL (ADR-0174).
     * See {@link EndeavourFourHull}.
     */
    public static final ShipOption ENDEAVOUR_4 = new ShipOption("endeavour4", "Endeavour 4",
            "the Endeavour, full SUPERCAPITAL refit: same 43 m hull and bridge; 175,000 EU Nullstar, 32,000 EU"
                    + " shield emitters, 48,000 EU hull fields, supercapital cores, engines, sensors and plate");

    /**
     * USS Endeavour 5: the Endeavour hull and layout with every graded system refitted to STRATEGIC (ADR-0174).
     * See {@link EndeavourFiveHull}.
     */
    public static final ShipOption ENDEAVOUR_5 = new ShipOption("endeavour5", "Endeavour 5",
            "the Endeavour, full STRATEGIC refit: same 43 m hull and bridge; 250,000 EU Nullstar and shield"
                    + " emitters, 200,000 EU hull fields, strategic cores, engines, sensors and plate");

    /**
     * The USS Thessaly (NCC-2210): an original supercapital line-breaker battlecruiser, twin prow blades either side of
     * an open spinal channel (ADR-0174). See {@link ThessalyHull} and {@code docs/uss-thessaly.md}.
     */
    public static final ShipOption THESSALY = new ShipOption("thessaly", "USS Thessaly",
            "supercapital line-breaker, 184 m, twin prow blades round an open spinal channel; two spinal mounts,"
                    + " four 175,000 EU Nullstars, siege torpedoes, three reactor plants; SUPERCAPITAL throughout");

    /**
     * The USS Concordance (NCC-2401): an original strategic fleet flagship, a ring round a command spindle with six
     * propulsion pods (ADR-0174). See {@link ConcordanceHull} and {@code docs/uss-concordance.md}.
     */
    public static final ShipOption CONCORDANCE = new ShipOption("concordance", "USS Concordance",
            "strategic fleet flagship, a 200 m ring round a command spindle, six pods; six 250,000 EU Nullstars,"
                    + " thirty 250,000 EU shield emitters, four reactor plants; STRATEGIC throughout");

    /** Original Strategic command dreadnought (issue #976). */
    public static final ShipOption AETERNUM = new ShipOption("aeternum", "USS Aeternum",
            "strategic dreadnought, 240 m arrowhead with crescent wings; ten decks, four electrical buses,"
                    + " twelve plants, three bridges and eight Nullstar launchers");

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
