package dev.voidcraft.model.station;

import java.util.List;

/**
 * The six roles Issue #18's scope names, as ordinary values rather than a closed enum.
 *
 * <p>Nothing in the protocol consults this list: a {@link StationRole} minted elsewhere is
 * admitted on exactly the same terms. The constants exist so the built-in bridge, the default
 * permission table, and the tests all name the same strings.
 */
public final class StationRoles {

    /** Ship-wide command and station administration. */
    public static final StationRole CAPTAIN = new StationRole("voidcraft", "captain");

    /** Flight control. */
    public static final StationRole HELM = new StationRole("voidcraft", "helm");

    /** Shields and weapons. */
    public static final StationRole TACTICAL = new StationRole("voidcraft", "tactical");

    /** Power, heat, and coolant. */
    public static final StationRole ENGINEERING = new StationRole("voidcraft", "engineering");

    /** Sensors and contacts. */
    public static final StationRole SCIENCE = new StationRole("voidcraft", "science");

    /** Repair, bulkheads, and breach response. */
    public static final StationRole DAMAGE_CONTROL = new StationRole("voidcraft", "damage_control");

    /**
     * The main viewer's own console (ADR-0078): which camera the bridge's shared screen shows. It holds
     * nothing but {@link CommandDomain#VIEWSCREEN}.
     */
    public static final StationRole VIEWSCREEN = new StationRole("voidcraft", "viewscreen");

    /**
     * Operations (ADR-0119): the tractor emitters, off the Tactical console so a gunner's console is weapons
     * only. It holds {@link CommandDomain#TRACTOR} and {@link CommandDomain#VIEWSCREEN}, never WEAPONS.
     */
    public static final StationRole OPERATIONS = new StationRole("voidcraft", "operations");

    /**
     * The Conn (ADR-0130): the one seat of a single-seat ship, holding every command domain so one person can
     * fly, fight and run her through the ordinary station pipeline. It is a role like any other — one station,
     * one session, one lease, one sensor observer — not a bypass: every command it sends still passes every
     * stage of the bus, and every outcome is still decided by the domain's own handler.
     */
    public static final StationRole CONN = new StationRole("voidcraft", "conn");

    /**
     * The Computer Station (ADR-0136 D3): the ship computer's own console. It holds {@link CommandDomain#COMMAND} and
     * {@link CommandDomain#VIEWSCREEN} — the Captain's whole-ship systems view and alert overview, the shared viewer,
     * and shipwide announcements — and nothing that flies, fights, routes power or works a beam. It is not a takeover
     * role: it acts on another console only by a yielding claim on a console nobody attends (ADR-0137), which gives way
     * to any crew member who sits down there and to the Captain's own claims.
     */
    public static final StationRole COMPUTER = new StationRole("voidcraft", "computer");

    /**
     * The Automation Console (ADR-0147): the ship's automation rules and switches. It holds
     * {@link CommandDomain#AUTOMATION} and {@link CommandDomain#VIEWSCREEN} and nothing that flies, fights or routes
     * power: a rule acts only from a server seat at the console of the role its action needs.
     */
    public static final StationRole AUTOMATION = new StationRole("voidcraft", "automation");

    /**
     * The Defense console (ADR-0148): the ship's hull polarization, breach containment, camouflage and cloak. It
     * holds {@link CommandDomain#DEFENSE} and {@link CommandDomain#VIEWSCREEN} and nothing that flies, fires or
     * raises the shields.
     */
    public static final StationRole DEFENSE = new StationRole("voidcraft", "defense");

    /**
     * The Transporter Operations console (ADR-0152): the ship's transporter installations. It holds
     * {@link CommandDomain#TRANSPORTER} and {@link CommandDomain#VIEWSCREEN} and nothing that flies, fires or raises
     * the shields.
     */
    public static final StationRole TRANSPORTER = new StationRole("voidcraft", "transporter");

    private StationRoles() {
    }

    /**
     * The built-in roles, in bridge order.
     *
     * @return the six roles Issue #18 ships, the viewer's console ADR-0078 adds, Operations (ADR-0119), the
     *     single-seat Conn (ADR-0130), the Computer Station (ADR-0136), the Automation Console (ADR-0147) and the
     *     Defense console (ADR-0148) and the Transporter Operations console (ADR-0152)
     */
    public static List<StationRole> builtIn() {
        return List.of(CAPTAIN, HELM, TACTICAL, ENGINEERING, SCIENCE, DAMAGE_CONTROL, VIEWSCREEN, OPERATIONS, CONN,
                COMPUTER, AUTOMATION, DEFENSE, TRANSPORTER);
    }
}
