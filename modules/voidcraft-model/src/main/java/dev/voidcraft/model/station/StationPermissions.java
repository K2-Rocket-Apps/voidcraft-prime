package dev.voidcraft.model.station;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which roles may request which domains, and which roles may preempt someone else's lease.
 *
 * <p>A table rather than a hierarchy. Ranking roles would make "Captain outranks Engineering"
 * mean "Captain may do Engineering's job", which is a different claim and not one the bridge
 * needs: a captain who wants the reactor throttled asks Engineering, and a captain who wants the
 * stick takes the helm station. Takeover is therefore a separate entitlement from domain
 * permission, and holding it grants no domain at all.
 *
 * <p>Exterior access is a third set, added by Issue #129 and deliberately not folded into either
 * of the other two. It is the project's first answer to VISION's open design question 6 — who
 * governs a ship's exterior — and it is expressed here, in the table a server already configures,
 * rather than as a parallel check beside the protocol.
 *
 * <p>Takeover is checked against the roles the requesting <i>actor</i> currently holds open
 * sessions for on that same ship — not against the role of the station being taken. That is what
 * lets a captain seated in the captain's chair preempt a rogue pilot at the helm, while a second
 * pilot walking up to the same helm console cannot.
 *
 * <p>Computer roles are a fourth set (ADR-0137 D1): a role that may claim the controls of an <i>unattended</i>
 * console, and gives them back the moment a crew member is granted a lease that holds them. Like takeover, it grants
 * no domain of its own, and a claim through it is refused while any crew member sits at a console holding the domain.
 *
 * <p>The table is extensible: {@link #with} returns a new table naming any role, including one
 * this module has never heard of. An unlisted role grants nothing, so an add-on that mints a role
 * and forgets to grant it a domain gets a station that can hold a lease and request nothing,
 * rather than one that can request everything.
 */
public record StationPermissions(
        Map<StationRole, Set<CommandDomain>> commandRoles,
        Set<StationRole> takeoverRoles,
        Set<StationRole> exteriorAccessRoles,
        Set<StationRole> computerRoles) {

    public StationPermissions {
        Objects.requireNonNull(commandRoles, "commandRoles");
        Objects.requireNonNull(takeoverRoles, "takeoverRoles");
        Objects.requireNonNull(exteriorAccessRoles, "exteriorAccessRoles");
        Objects.requireNonNull(computerRoles, "computerRoles");
        Map<StationRole, Set<CommandDomain>> copy = new LinkedHashMap<>();
        commandRoles.forEach((role, domains) -> {
            Objects.requireNonNull(role, "role");
            copy.put(role, Set.copyOf(Objects.requireNonNull(domains, "domains")));
        });
        commandRoles = Map.copyOf(copy);
        takeoverRoles = Set.copyOf(takeoverRoles);
        exteriorAccessRoles = Set.copyOf(exteriorAccessRoles);
        computerRoles = Set.copyOf(computerRoles);
    }

    /**
     * A table with no computer role: the shape every table had before ADR-0137.
     *
     * @param commandRoles which roles may request which domains
     * @param takeoverRoles the roles entitled to preempt a lease
     * @param exteriorAccessRoles the roles entitled to open the hull to space
     */
    public StationPermissions(Map<StationRole, Set<CommandDomain>> commandRoles, Set<StationRole> takeoverRoles,
            Set<StationRole> exteriorAccessRoles) {
        this(commandRoles, takeoverRoles, exteriorAccessRoles, Set.of());
    }

    /**
     * The built-in bridge table.
     *
     * <p>Every domain listed here has, or is a declared extension point for, the systems the six
     * roles operate. The domains with no registered command kind yet grant nothing until an issue
     * adds one, so listing them costs no authority.
     *
     * @return the standard permissions
     */
    public static StationPermissions standard() {
        Map<StationRole, Set<CommandDomain>> table = new LinkedHashMap<>();
        // Every bridge role may ask the shared main viewer to change what it shows (ADR-0078 D3): the
        // screen is on the wall for the whole bridge, and the request still needs the seat's own lease.
        table.put(StationRoles.CAPTAIN, Set.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.HELM,
                Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.TACTICAL,
                Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS, CommandDomain.TRACTOR, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.ENGINEERING, Set.of(CommandDomain.POWER, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.SCIENCE, Set.of(CommandDomain.SENSORS, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.DAMAGE_CONTROL, Set.of(CommandDomain.DAMAGE_CONTROL, CommandDomain.VIEWSCREEN));
        table.put(StationRoles.VIEWSCREEN, Set.of(CommandDomain.VIEWSCREEN));
        // ADR-0119: the beams' own console. Tactical keeps TRACTOR too, so its server seats (towing scenarios,
        // the dev tractor command) still work the beams.
        table.put(StationRoles.OPERATIONS, Set.of(CommandDomain.TRACTOR, CommandDomain.VIEWSCREEN));
        // ADR-0130: the single-seat Conn holds every domain, because on a one-seat ship there is nobody else to
        // ask. It is exterior-entitled for the same reason: her one airlock is worked from that seat. It is not
        // a takeover role: sitting at a Conn entitles nobody to preempt a lease on another console. The domains
        // are listed rather than taken from CommandDomain.values() so a domain added later is granted to the
        // Conn by a decision, not by accident.
        table.put(StationRoles.CONN, Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION, CommandDomain.WEAPONS,
                CommandDomain.SHIELDS, CommandDomain.TRACTOR, CommandDomain.POWER, CommandDomain.SENSORS,
                CommandDomain.DAMAGE_CONTROL, CommandDomain.VIEWSCREEN, CommandDomain.COMMAND,
                // ADR-0147: decided, as this comment asks: the one seat of a single-seat ship holds the ship's
                // automation too. Rule edits still need a seat at an Automation Console (the edit channel).
                CommandDomain.AUTOMATION,
                // ADR-0148: a one-seat ship's pilot works her hull fields too.
                CommandDomain.DEFENSE,
                // ADR-0152: and her transporter, should she carry one.
                CommandDomain.TRANSPORTER));
        // ADR-0136 D3: the Computer Station sees what a Captain's console sees and announces to the ship; it holds no
        // domain that acts on a system and it is not a takeover role. It is a computer role (ADR-0137 D1): it may
        // claim an unattended console's controls, and gives them back to the first crew member who takes them.
        table.put(StationRoles.COMPUTER, Set.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN));
        // ADR-0147: the Automation Console edits the ship's rules and switches and shares the main viewer. Its rules
        // act from server seats at the consoles their actions need, never through this role.
        table.put(StationRoles.AUTOMATION, Set.of(CommandDomain.AUTOMATION, CommandDomain.VIEWSCREEN));
        // ADR-0148: the Defense console works the hull fields and shares the main viewer.
        table.put(StationRoles.DEFENSE, Set.of(CommandDomain.DEFENSE, CommandDomain.VIEWSCREEN));
        // ADR-0152: the Transporter Operations console works the transporters and shares the main viewer.
        table.put(StationRoles.TRANSPORTER, Set.of(CommandDomain.TRANSPORTER, CommandDomain.VIEWSCREEN));
        return new StationPermissions(table, Set.of(StationRoles.CAPTAIN),
                Set.of(StationRoles.DAMAGE_CONTROL, StationRoles.CONN), Set.of(StationRoles.COMPUTER));
    }

    /**
     * This table with one role's domains replaced.
     *
     * @param role the role, which need not be a built-in
     * @param domains the domains that role may request
     * @return the extended table
     */
    public StationPermissions with(StationRole role, Set<CommandDomain> domains) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(domains, "domains");
        Map<StationRole, Set<CommandDomain>> table = new LinkedHashMap<>(commandRoles);
        table.put(role, Set.copyOf(domains));
        return new StationPermissions(table, takeoverRoles, exteriorAccessRoles, computerRoles);
    }

    /**
     * This table with one more role entitled to preempt a lease.
     *
     * @param role the role
     * @return the extended table
     */
    public StationPermissions withTakeover(StationRole role) {
        Objects.requireNonNull(role, "role");
        Set<StationRole> roles = new LinkedHashSet<>(takeoverRoles);
        roles.add(role);
        return new StationPermissions(commandRoles, roles, exteriorAccessRoles, computerRoles);
    }

    /**
     * This table with one more role entitled to open the hull to space.
     *
     * @param role the role
     * @return the extended table
     */
    public StationPermissions withExteriorAccess(StationRole role) {
        Objects.requireNonNull(role, "role");
        Set<StationRole> roles = new LinkedHashSet<>(exteriorAccessRoles);
        roles.add(role);
        return new StationPermissions(commandRoles, takeoverRoles, roles, computerRoles);
    }

    /**
     * This table with the exterior-access entitlement replaced outright.
     *
     * @param roles the roles entitled to open the hull to space; may be empty, which entitles
     *     nobody and is a legitimate server policy rather than a misconfiguration
     * @return the amended table
     */
    public StationPermissions withExteriorAccessRoles(Set<StationRole> roles) {
        Objects.requireNonNull(roles, "roles");
        return new StationPermissions(commandRoles, takeoverRoles, Set.copyOf(roles), computerRoles);
    }

    /**
     * This table with the computer roles replaced outright (ADR-0137 D1).
     *
     * @param roles the roles that may claim an unattended console's controls; may be empty, which leaves the ship
     *     computer able to diagnose and announce but never to act beyond its own station
     * @return the amended table
     */
    public StationPermissions withComputerRoles(Set<StationRole> roles) {
        Objects.requireNonNull(roles, "roles");
        return new StationPermissions(commandRoles, takeoverRoles, exteriorAccessRoles, Set.copyOf(roles));
    }

    /**
     * Whether a role may claim an unattended console's controls, giving them back to the crew (ADR-0137 D1).
     *
     * @param role the seated role
     * @return true when the role's console claims are yielding claims
     */
    public boolean claimsUnattended(StationRole role) {
        Objects.requireNonNull(role, "role");
        return computerRoles.contains(role);
    }

    /**
     * Whether a role may cycle a lock toward vacuum, or hand-crank a door past its interlock.
     *
     * <p>A third entitlement rather than a third domain, and a narrower one than the domain it sits
     * inside. What it gates is the <em>airlock</em> — cycling one either way, and hand-cranking any
     * door past its interlock — not doors in general: a role with the Damage Control domain and no
     * entitlement still opens, closes and automates every ordinary door and bulkhead on the ship.
     * A server that wants a second role able to work bulkheads during an emergency grants it
     * {@link CommandDomain#DAMAGE_CONTROL} and leaves this set alone; that role then works
     * bulkheads and is refused at the lock, which is the separation this exists for.
     *
     * <p>Both directions of a cycle need it, not only the outward one. An earlier draft entitled
     * the outward half alone, on the reasoning that moving between a lock and the ship is ordinary
     * door work; independent review showed that walks around itself, because an actor who may run
     * either half unentitled can run both — out through an evacuated lock's outer door, which the
     * interlock permits precisely because the lock is empty, and then inward.
     *
     * <p><b>The shipped default is deliberately permissive.</b> {@link #standard()} entitles
     * {@code voidcraft:damage_control} and the single-seat {@code voidcraft:conn} (ADR-0130), which are
     * also the only roles holding the {@code DAMAGE_CONTROL} domain, so out of the box "whoever may work
     * doors may work the lock".
     * Narrowing it is an operator action — {@link #withExteriorAccessRoles} takes any set,
     * including the empty one — and the separation only bites once a server has granted a second
     * role the domain. That is a starting position, not the whole answer to who may open a hull.
     *
     * <p>Holding it grants no domain: a role that is entitled here and has no
     * {@code DAMAGE_CONTROL} domain is refused one stage earlier, for the ordinary reason.
     *
     * @param role the seated role
     * @return true when the request is entitled to reach the lease check
     */
    public boolean mayAccessExterior(StationRole role) {
        Objects.requireNonNull(role, "role");
        return exteriorAccessRoles.contains(role);
    }

    /**
     * Whether a role may request commands in a domain.
     *
     * @param role the seated role
     * @param domain the command's domain
     * @return true when the request is permitted to reach the lease check
     */
    public boolean allows(StationRole role, CommandDomain domain) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(domain, "domain");
        return commandRoles.getOrDefault(role, Set.of()).contains(domain);
    }

    /**
     * Whether holding an open session in this role entitles its actor to preempt another lease.
     *
     * @param role the role the actor holds elsewhere on the ship
     * @return true when takeover is entitled
     */
    public boolean mayTakeOver(StationRole role) {
        Objects.requireNonNull(role, "role");
        return takeoverRoles.contains(role);
    }
}
