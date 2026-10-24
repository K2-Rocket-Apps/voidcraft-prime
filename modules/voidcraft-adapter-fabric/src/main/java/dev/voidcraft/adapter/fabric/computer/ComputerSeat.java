package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.ComputerLinks;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;

/**
 * The one seat a ship computer action is submitted from (ADR-0136 D4, ADR-0137 D5): the console or chair the caller
 * sits at, through that console's own entry points so it shares their sequence and control-taking; or the caller's
 * shipboard link, through the link's own session and sequence. Either way it is the session the server resolved as
 * the caller's seat, and nothing else.
 */
interface ComputerSeat {

    /** @return the ship the seat is aboard */
    ShipKey ship();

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
     * The caller's seat, found from server state and checked against the station the server resolved for them.
     *
     * @param caller the resolved caller, who must be seated
     * @param tick the tick
     * @return the seat, empty when the caller's resolved seat is not one they hold in front of them or by link
     */
    static Optional<ComputerSeat> of(LumenCaller caller, TickStamp tick) {
        Objects.requireNonNull(caller, "caller");
        LumenCaller.Seat seat = caller.seat().orElse(null);
        if (seat == null) {
            return Optional.empty();
        }
        Optional<ServerPlayer> player = LumenBridge.player(caller.actor());
        Optional<BridgeStationBlockEntity> console = player.flatMap(SeatedConsoles::of)
                .filter(at -> at.stationId().filter(seat.station()::equals).isPresent());
        if (console.isPresent() && console.get().boundShip().isPresent()) {
            return Optional.of(new Console(console.get(), player.orElseThrow()));
        }
        return BridgeStationBridge.computerLinks()
                .flatMap(links -> links.linkOf(caller.actor())
                        .filter(link -> link.session().equals(seat.session()) && link.station().equals(seat.station()))
                        .map(link -> new Link(links, link, tick)));
    }

    /** A console or chair the caller sits at. */
    record Console(BridgeStationBlockEntity at, ServerPlayer player) implements ComputerSeat {

        @Override
        public ShipKey ship() {
            return at.boundShip().orElseThrow();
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

    /** The caller's shipboard computer link. */
    record Link(ComputerLinks links, ComputerLinks.Link link, TickStamp tick) implements ComputerSeat {

        @Override
        public ShipKey ship() {
            return link.ship().ship();
        }

        @Override
        public Optional<CommandAcknowledgement> submit(StationCommandKind kind, CommandTarget target,
                CommandPayload payload) {
            return links.submit(actor(), kind, target, payload, tick);
        }

        @Override
        public boolean engageRunning() {
            return BridgeStationBridge.statusSource().map(source -> source.engageStatus(ship()).active())
                    .orElse(false);
        }

        @Override
        public boolean designates() {
            SessionKey session = link.session();
            return BridgeStationBridge.statusSource()
                    .flatMap(source -> source.designatedTarget(session, ship(), StationRoles.TACTICAL)).isPresent();
        }

        @Override
        public Optional<CommandAcknowledgement> engage(boolean engage, EngagementRules rules) {
            // The Tactical key's order, as the key submits it (ADR-0087, ADR-0100): a link sits at no Helm or Tactical
            // console, so there are no controls of its own to take first.
            return submit(StationCommandKinds.WEAPON_SET_ENGAGE_ALL, new CommandTarget.OnShip(ship()),
                    new CommandPayload.EngageAllPayload(engage, rules));
        }

        private ActorKey actor() {
            return link.actor();
        }
    }
}
