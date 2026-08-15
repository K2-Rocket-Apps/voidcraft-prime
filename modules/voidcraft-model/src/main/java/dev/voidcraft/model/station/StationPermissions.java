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
 * <p>Takeover is checked against the roles the requesting <i>actor</i> currently holds open
 * sessions for on that same ship — not against the role of the station being taken. That is what
 * lets a captain seated in the captain's chair preempt a rogue pilot at the helm, while a second
 * pilot walking up to the same helm console cannot.
 *
 * <p>The table is extensible: {@link #with} returns a new table naming any role, including one
 * this module has never heard of. An unlisted role grants nothing, so an add-on that mints a role
 * and forgets to grant it a domain gets a station that can hold a lease and request nothing,
 * rather than one that can request everything.
 */
public record StationPermissions(
        Map<StationRole, Set<CommandDomain>> commandRoles, Set<StationRole> takeoverRoles) {

    public StationPermissions {
        Objects.requireNonNull(commandRoles, "commandRoles");
        Objects.requireNonNull(takeoverRoles, "takeoverRoles");
        Map<StationRole, Set<CommandDomain>> copy = new LinkedHashMap<>();
        commandRoles.forEach((role, domains) -> {
            Objects.requireNonNull(role, "role");
            copy.put(role, Set.copyOf(Objects.requireNonNull(domains, "domains")));
        });
        commandRoles = Map.copyOf(copy);
        takeoverRoles = Set.copyOf(takeoverRoles);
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
        table.put(StationRoles.CAPTAIN, Set.of(CommandDomain.COMMAND));
        table.put(StationRoles.HELM, Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION));
        table.put(StationRoles.TACTICAL, Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS));
        table.put(StationRoles.ENGINEERING, Set.of(CommandDomain.POWER));
        table.put(StationRoles.SCIENCE, Set.of(CommandDomain.SENSORS));
        table.put(StationRoles.DAMAGE_CONTROL, Set.of(CommandDomain.DAMAGE_CONTROL));
        return new StationPermissions(table, Set.of(StationRoles.CAPTAIN));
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
        return new StationPermissions(table, takeoverRoles);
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
        return new StationPermissions(commandRoles, roles);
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
