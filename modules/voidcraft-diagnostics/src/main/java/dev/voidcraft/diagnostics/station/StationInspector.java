package dev.voidcraft.diagnostics.station;

import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic view of one ship's stations, seats, and leases.
 *
 * <p>Everything here is read from retained authoritative state. Nothing recomputes entitlement or
 * invents a seat: an inspector that could disagree with the protocol would be worse than no
 * inspector, because it would be believed.
 *
 * <p>Unlike the replication projections, this is a developer surface and does name server
 * identities — lease ids, session ids, actor ids — because "why was that command refused?" is not
 * answerable without them. It is reached through the same audited, privileged path the other
 * inspectors use, and never through a client projection.
 */
@CalledOn(ThreadRole.GAME)
public final class StationInspector {

    private final StationProtocol protocol;
    private final StationRegistry stations;

    /**
     * @param protocol the live session and lease state
     * @param stations the physical station index
     */
    public StationInspector(StationProtocol protocol, StationRegistry stations) {
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.stations = Objects.requireNonNull(stations, "stations");
    }

    /**
     * Inspects one ship's bridge.
     *
     * @param ship the ship
     * @param tick the inspecting tick
     * @return the inspection
     */
    public ShipInspection inspect(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<StationLine> lines = new ArrayList<>();
        for (StationDescriptor station : stations.stationsOf(ship)) {
            List<ControlLease> held = protocol.leasesAt(station.id());
            lines.add(new StationLine(
                    station.id().value(),
                    station.role().id(),
                    station.cell().x() + "," + station.cell().y() + "," + station.cell().z(),
                    station.sharing().name(),
                    held.size(),
                    held.isEmpty() ? Optional.empty() : Optional.of(held.get(0).id()),
                    held.isEmpty()
                            ? Optional.empty()
                            : Optional.of(held.get(0).actor().value()),
                    held.isEmpty()
                            ? Optional.empty()
                            : Optional.of(Math.max(0L, held.get(0).expiresTick() - tick.tick()))));
        }
        List<SeatLine> seats = new ArrayList<>();
        int open = 0;
        for (StationSession session : protocol.sessionsOf(ship)) {
            if (session.state() == SessionState.OPEN) {
                open++;
            }
            seats.add(new SeatLine(
                    session.key().session(),
                    session.key().incarnation(),
                    session.actor().value(),
                    session.station().value(),
                    session.role().id(),
                    session.state().name(),
                    session.access().name(),
                    protocol.leaseOf(session.key()).map(ControlLease::id),
                    Math.max(0L, tick.tick() - session.lastActiveTick())));
        }
        return new ShipInspection(ship, lines, seats, open);
    }

    /**
     * One station's physical binding and who is holding it.
     *
     * @param stationId the station identity
     * @param role the station's role identifier
     * @param cell the ship-local cell, as {@code x,y,z}
     * @param sharing exclusive or shared
     * @param holders how many live leases the station carries
     * @param leaseId the first holder's lease id, empty when unheld
     * @param holderActor the first holder's actor id, empty when unheld
     * @param remainingTicks ticks until that lease lapses, empty when unheld
     */
    public record StationLine(
            long stationId,
            String role,
            String cell,
            String sharing,
            int holders,
            Optional<Long> leaseId,
            Optional<Long> holderActor,
            Optional<Long> remainingTicks) {
    }

    /**
     * One crew seat.
     *
     * @param sessionId the transport session
     * @param incarnation the connect generation
     * @param actor the resolved actor
     * @param stationId the seat
     * @param role the seat's role identifier
     * @param state the session lifecycle
     * @param access physical or remote
     * @param leaseId the lease this seat holds, empty when it holds none
     * @param idleTicks how long since the session was last seen
     */
    public record SeatLine(
            long sessionId,
            long incarnation,
            long actor,
            long stationId,
            String role,
            String state,
            String access,
            Optional<Long> leaseId,
            long idleTicks) {
    }

    /**
     * One ship's bridge, bounded by its bound stations and live crew.
     *
     * @param ship the ship
     * @param stations every bound station, in station order
     * @param seats every live seat, in session order
     * @param openSeats how many seats are open rather than suspended
     */
    public record ShipInspection(
            ShipKey ship, List<StationLine> stations, List<SeatLine> seats, int openSeats) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            stations = List.copyOf(Objects.requireNonNull(stations, "stations"));
            seats = List.copyOf(Objects.requireNonNull(seats, "seats"));
        }
    }
}
