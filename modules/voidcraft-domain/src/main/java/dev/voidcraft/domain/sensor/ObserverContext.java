package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Who an observer is, on which ship, in which seat, and therefore what they may be told.
 *
 * <p>The grants are derived from {@link StationPermissions} rather than declared here. Issue #18
 * already owns the role-to-domain table, and a second table would drift from it the first time a
 * role gained a domain — which is precisely how a confidentiality boundary quietly widens.
 *
 * <p>An observer's context is immutable. A crew member who changes seats becomes a new context and
 * the ledger applies a permission change to their contacts, which is what makes "what happens to
 * knowledge when a role changes" a decision with a name rather than an accident of mutation.
 *
 * @param id the observer identity
 * @param actor the resolved actor behind it
 * @param ship the ship the observer is crewing
 * @param role the seat's role
 * @param alliance the alliance the ship belongs to, zero for none
 * @param grants the command domains the role holds
 * @param share how far this observer's own acquisitions may travel
 */
public record ObserverContext(
        ObserverId id,
        ActorKey actor,
        ShipKey ship,
        StationRole role,
        long alliance,
        Set<CommandDomain> grants,
        SharePolicy share) {

    public ObserverContext {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(grants, "grants");
        Objects.requireNonNull(share, "share");
        if (alliance < 0L) {
            throw new IllegalArgumentException("alliance must not be negative, got " + alliance);
        }
        grants = Set.copyOf(grants);
    }

    /**
     * Builds a context whose grants come from a permission table.
     *
     * @param id the observer identity
     * @param actor the resolved actor
     * @param ship the crewed ship
     * @param role the seat's role
     * @param alliance the alliance, zero for none
     * @param permissions the role-to-domain table
     * @param share the sharing policy for this observer's acquisitions
     * @return the context
     */
    public static ObserverContext seated(
            ObserverId id,
            ActorKey actor,
            ShipKey ship,
            StationRole role,
            long alliance,
            StationPermissions permissions,
            SharePolicy share) {
        Objects.requireNonNull(permissions, "permissions");
        Objects.requireNonNull(role, "role");
        Set<CommandDomain> granted = EnumSet.noneOf(CommandDomain.class);
        for (CommandDomain domain : CommandDomain.values()) {
            if (permissions.allows(role, domain)) {
                granted.add(domain);
            }
        }
        return new ObserverContext(id, actor, ship, role, alliance, granted, share);
    }

    /**
     * Whether this observer and another are on the same ship.
     *
     * @param other the other observer
     * @return true when both crew one hull
     */
    public boolean sameCrew(ObserverContext other) {
        Objects.requireNonNull(other, "other");
        return ship.equals(other.ship);
    }

    /**
     * Whether this observer and another are allied.
     *
     * <p>Alliance zero means "no alliance" and never matches, including itself. A default-valued
     * field must not make two unrelated ships allies.
     *
     * @param other the other observer
     * @return true when both hold the same non-zero alliance
     */
    public boolean allied(ObserverContext other) {
        Objects.requireNonNull(other, "other");
        return alliance != 0L && alliance == other.alliance;
    }
}
