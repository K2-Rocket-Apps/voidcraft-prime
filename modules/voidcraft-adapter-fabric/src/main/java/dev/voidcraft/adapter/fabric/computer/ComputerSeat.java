package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ShipComputerSeats;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;

/**
 * The one seat a ship computer action is submitted from (ADR-0141 D2): the console or chair the speaker sits at,
 * through that console's own entry points, when it holds the controls the action needs — their own key press; or else
 * the ship's own computer seat, which belongs to the ship and outlasts whoever gave the order. Either way it is a
 * session the server resolved for this caller, and nothing else.
 */
interface ComputerSeat {

    /** @return the ship the seat is aboard */
    ShipKey ship();

    /** @return the seat's session, whose picture contact tokens belong to */
    SessionKey session();

    /** @return whether this is the ship's own computer seat, which may take an unattended console for an order */
    boolean computer();

    /**
     * Submits one command under the seat's session.
     *
     * @param kind the kind
     * @param target the target
     * @param payload the payload
     * @return the submit-time answer, empty when the seat has no live session
     */
    Optional<CommandAcknowledgement> submit(StationCommandKind kind, CommandTarget target, CommandPayload payload);

    /** @return whether the ship's ENGAGE ALL is running, read before an order */
    boolean engageRunning();

    /** @return whether this seat has designated a target, which a pursuit needs */
    boolean designates();

    /**
     * Orders ENGAGE ALL to engage or stand down, as the Tactical key would.
     *
     * @param engage engage or stand down
     * @param rules what a new engagement may choose
     * @return the submit-time answer, empty when the seat has no live session
     */
    Optional<CommandAcknowledgement> engage(boolean engage, EngagementRules rules);

    /**
     * The seat an action needing {@code needs} is submitted from.
     *
     * @param caller the resolved caller
     * @param needs the domains the action needs, any one of them; empty for an action any seat may take
     * @param tick the tick
     * @return the seat, empty when the caller has neither a seat of their own nor a ship computer seat to act from
     */
    static Optional<ComputerSeat> of(LumenCaller caller, Set<CommandDomain> needs, TickStamp tick) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(needs, "needs");
        Optional<ComputerSeat> own = caller.own()
                .filter(seat -> needs.isEmpty() || !Collections.disjoint(seat.domains(), needs))
                .flatMap(seat -> console(caller, seat));
        if (own.isPresent()) {
            return own;
        }
        Optional<ShipComputerSeats> seats = BridgeStationBridge.shipComputers();
        Optional<ComputerSeat> computer = caller.seat()
                .filter(seat -> seats.map(held -> held.ownsSession(seat.session())).orElse(false))
                .map(seat -> new Ship(seats.orElseThrow(), caller.ship().orElseThrow(), seat.session(), tick));
        if (computer.isPresent()) {
            return computer;
        }
        // A ship whose computer has no station to sit at acts only through the speaker's own seat.
        return caller.own().flatMap(seat -> console(caller, seat));
    }

    private static Optional<ComputerSeat> console(LumenCaller caller, LumenCaller.Seat seat) {
        Optional<ServerPlayer> player = LumenBridge.player(caller.actor());
        return player.flatMap(SeatedConsoles::of)
                .filter(at -> at.stationId().filter(seat.station()::equals).isPresent())
                .filter(at -> at.boundShip().isPresent())
                .map(at -> new Console(at, player.orElseThrow(), seat.session()));
    }

    /** A console or chair the speaker sits at. */
    record Console(BridgeStationBlockEntity at, ServerPlayer player, SessionKey session) implements ComputerSeat {

        @Override
        public ShipKey ship() {
            return at.boundShip().orElseThrow();
        }

        @Override
        public boolean computer() {
            return false;
        }

        @Override
        public Optional<CommandAcknowledgement> submit(StationCommandKind kind, CommandTarget target,
                CommandPayload payload) {
            return at.submitForComputer(player, kind, target, payload);
        }

        @Override
        public boolean engageRunning() {
            return at.engageRunning();
        }

        @Override
        public boolean designates() {
            return at.designatesForComputer(player);
        }

        @Override
        public Optional<CommandAcknowledgement> engage(boolean engage, EngagementRules rules) {
            return at.engageForComputer(player, engage, rules);
        }
    }

    /** The ship's own computer seat. */
    record Ship(ShipComputerSeats seats, ShipKey ship, SessionKey session, TickStamp tick) implements ComputerSeat {

        @Override
        public boolean computer() {
            return true;
        }

        @Override
        public Optional<CommandAcknowledgement> submit(StationCommandKind kind, CommandTarget target,
                CommandPayload payload) {
            return seats.submit(ship, kind, target, payload, tick);
        }

        @Override
        public boolean engageRunning() {
            return BridgeStationBridge.statusSource().map(source -> source.engageStatus(ship).active())
                    .orElse(false);
        }

        @Override
        public boolean designates() {
            // A designation is kept under the role of the seat that made it, and this seat's role is the computer's.
            return BridgeStationBridge.statusSource()
                    .flatMap(source -> source.designatedTarget(session, ship, StationRoles.COMPUTER)).isPresent();
        }

        @Override
        public Optional<CommandAcknowledgement> engage(boolean engage, EngagementRules rules) {
            // The Tactical key's order, as the key submits it (ADR-0087, ADR-0100): the computer's seat sits at no
            // Helm or Tactical console, so there are no controls of its own to take first.
            return submit(StationCommandKinds.WEAPON_SET_ENGAGE_ALL, new CommandTarget.OnShip(ship),
                    new CommandPayload.EngageAllPayload(engage, rules));
        }
    }
}
