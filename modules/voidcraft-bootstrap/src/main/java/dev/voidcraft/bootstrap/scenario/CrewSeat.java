package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;

/**
 * One scripted crew member sitting at one real console.
 *
 * <p>The seat is a real station session, opened through the same gateway a console block opens one
 * through, at a station a placed console block bound. Its access mode is
 * {@code StationAccessMode.SERVER}, the protocol's own mode for "server-run automation crew": it
 * waives the proximity check, because there is no body to measure, and nothing else. The session's
 * observer is reconciled into the sensor ledger like any seated crew member's, so what this seat
 * knows about other ships is exactly what its ship's arrays have told it.
 *
 * <p><b>This is not an NPC.</b> There is no entity, no pathfinding and no decision-making: the
 * scenario script decides when the seat presses a key, and the production pipeline decides what
 * the key does.
 */
public final class CrewSeat {

    private final String name;
    private final ActorKey actor;
    private final ShipKey ship;
    private final StationRole role;
    private final StationDescriptor station;
    private final SessionKey session;
    private final boolean leased;
    private long nextSequence = 1L;
    private long nextRepairAction = 1L;

    CrewSeat(String name, ActorKey actor, ShipKey ship, StationRole role, StationDescriptor station,
            SessionKey session, boolean leased) {
        this.name = Objects.requireNonNull(name, "name");
        this.actor = Objects.requireNonNull(actor, "actor");
        this.ship = Objects.requireNonNull(ship, "ship");
        this.role = Objects.requireNonNull(role, "role");
        this.station = Objects.requireNonNull(station, "station");
        this.session = Objects.requireNonNull(session, "session");
        this.leased = leased;
    }

    /** @return who this is, such as {@code Resolute gunner} */
    public String name() {
        return name;
    }

    /** @return the actor the seat is opened for, and the principal its rounds carry */
    public ActorKey actor() {
        return actor;
    }

    /** @return the ship the console is on */
    public ShipKey ship() {
        return ship;
    }

    /** @return the station's role */
    public StationRole role() {
        return role;
    }

    /** @return the console's station */
    public StationDescriptor station() {
        return station;
    }

    /** @return the session */
    public SessionKey session() {
        return session;
    }

    /** @return whether the seat holds its station's control lease */
    public boolean leased() {
        return leased;
    }

    /** @return the next envelope sequence, strictly increasing per session as a console's is */
    long takeSequence() {
        return nextSequence++;
    }

    /** @return the next repair action sequence */
    long takeRepairAction() {
        return nextRepairAction++;
    }

    @Override
    public String toString() {
        return name + " (" + role + " at " + station.id() + ")";
    }
}
