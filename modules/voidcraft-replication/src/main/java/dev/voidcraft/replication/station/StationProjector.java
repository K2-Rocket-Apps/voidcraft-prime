package dev.voidcraft.replication.station;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.station.StationSubscription;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds per-observer station projections and interest sets from authoritative crew state.
 *
 * <p>Two entitlements, kept apart on purpose. Seat and control state are <b>crew</b> information:
 * every member of a ship's crew needs to see who is flying and whether the helm is held, and none
 * of them learns another station's internals by knowing it. Subsystem topics are <b>role</b>
 * information, derived from the same permission table that decides what a role may request, so a
 * science officer's subscription cannot quietly contain Engineering's power detail.
 *
 * <p>An unentitled observer receives an omitted projection, never a redacted one. A row with the
 * fields blanked still tells an enemy that a station exists and is crewed.
 *
 * <p>This projector clears no dirty flags and holds no per-observer queue: the dispatcher that
 * fans a delta out to every observer is Issue #49's, and a projector that consumed the update for
 * the first observer would starve the rest.
 */
public final class StationProjector {

    /**
     * The interest set one observer has earned.
     *
     * @param relation the observer's relationship to the ship
     * @param role the role the observer is seated in, empty when they are not crew
     * @param permissions the role table in force
     * @return the subscription
     */
    public StationSubscription subscriptionFor(
            ObserverRelation relation, Optional<StationRole> role, StationPermissions permissions) {
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(permissions, "permissions");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return StationSubscription.NONE;
        }
        Set<CommandDomain> domains = new LinkedHashSet<>();
        role.ifPresent(seated -> {
            for (CommandDomain domain : CommandDomain.values()) {
                if (permissions.allows(seated, domain)) {
                    domains.add(domain);
                }
            }
        });
        return new StationSubscription(true, domains);
    }

    /**
     * Projects one crew seat for one observer.
     *
     * @param protocol the authoritative session and lease state
     * @param session the seat
     * @param relation the observer's relationship
     * @param names the display-label port
     * @return the projection, omitted when the observer is not entitled
     */
    public StationSessionProjection projectSeat(
            StationProtocol protocol, SessionKey session, ObserverRelation relation, CrewNames names) {
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(names, "names");
        if (!crewVisible(relation)) {
            return StationSessionProjection.omitted();
        }
        Optional<StationSession> seated = protocol.session(session);
        if (seated.isEmpty()) {
            return StationSessionProjection.omitted();
        }
        StationSession crew = seated.get();
        return new StationSessionProjection(
                true,
                Optional.of(crew.role()),
                Optional.of(crew.state()),
                Optional.of(crew.access()),
                protocol.leaseOf(session).isPresent(),
                names.nameOf(crew.actor()));
    }

    /**
     * Projects every crew seat on one ship, in session order.
     *
     * @param protocol the authoritative session and lease state
     * @param ship the ship
     * @param relation the observer's relationship
     * @param names the display-label port
     * @return the projections, empty when the observer is not entitled
     */
    public List<StationSessionProjection> projectCrew(
            StationProtocol protocol, ShipKey ship, ObserverRelation relation, CrewNames names) {
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(ship, "ship");
        if (!crewVisible(relation)) {
            return List.of();
        }
        List<StationSessionProjection> crew = new ArrayList<>();
        for (StationSession session : protocol.sessionsOf(ship)) {
            crew.add(projectSeat(protocol, session.key(), relation, names));
        }
        return List.copyOf(crew);
    }

    /**
     * Projects one station's control state for one observer.
     *
     * @param protocol the authoritative session and lease state
     * @param stations the physical station index
     * @param station the station
     * @param relation the observer's relationship
     * @param names the display-label port
     * @param tick the projecting tick, for the coarse remaining-time field
     * @return the projection, omitted when the observer is not entitled
     */
    public ControlLeaseProjection projectControl(
            StationProtocol protocol,
            StationRegistry stations,
            StationId station,
            ObserverRelation relation,
            CrewNames names,
            TickStamp tick) {
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(tick, "tick");
        Optional<StationDescriptor> descriptor = stations.descriptor(station);
        if (!crewVisible(relation) || descriptor.isEmpty()) {
            return ControlLeaseProjection.omitted();
        }
        StationDescriptor bound = descriptor.get();
        List<ControlLease> held = protocol.leasesAt(station);
        if (held.isEmpty()) {
            return new ControlLeaseProjection(
                    true,
                    Optional.of(bound.role()),
                    Optional.of(bound.sharing()),
                    false,
                    Optional.empty(),
                    Optional.empty());
        }
        ControlLease lease = held.get(0);
        return new ControlLeaseProjection(
                true,
                Optional.of(bound.role()),
                Optional.of(bound.sharing()),
                true,
                Optional.of(names.nameOf(lease.actor()).orElse("")),
                Optional.of(Math.max(0L, lease.expiresTick() - tick.tick())));
    }

    private static boolean crewVisible(ObserverRelation relation) {
        return relation == ObserverRelation.OWNER || relation == ObserverRelation.ALLIED;
    }
}
