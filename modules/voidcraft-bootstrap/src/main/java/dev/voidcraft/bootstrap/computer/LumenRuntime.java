package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.computer.ConsoleTools;
import dev.voidcraft.adapter.fabric.computer.LumenBridge;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenService;
import dev.voidcraft.application.computer.ShipComputerSeats;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.computer.ComputerPowerPort;
import dev.voidcraft.domain.computer.ShipComputers;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.station.ConsoleClaims;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ship computer's server half for one server run (ADR-0136, ADR-0141): the availability resolver, each ship's own
 * computer seat, the caller resolver, the tool registry and the tap that lets read tools answer from what each seat was
 * sent, composed in one place and installed behind the transport's seam; and the tick that renews the seats and
 * returns the computer's console claims when a ship's computer stops working.
 */
public final class LumenRuntime {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    private final LumenService service;
    private final SeatProjections seats = new SeatProjections();
    private final ShipComputers computers;
    private final ShipComputerSeats shipSeats;
    private final AnnounceTool announce;
    private final ConsoleClaims claims;
    private final ServerLumenCallers callers;
    private final OutageGrace grace;

    private LumenRuntime(LumenService service, ShipComputers computers, ShipComputerSeats shipSeats,
            AnnounceTool announce, ConsoleClaims claims, ServerLumenCallers callers, OutageGrace grace) {
        this.callers = callers;
        this.grace = grace;
        this.service = service;
        this.computers = computers;
        this.shipSeats = shipSeats;
        this.announce = announce;
        this.claims = claims;
    }

    /**
     * Composes and installs the ship computer for this run.
     *
     * @param server the live server
     * @param config the operator's switches
     * @param ships the Valkyrien Skies adapter
     * @param gateway the station protocol's application face
     * @param permissions the server's role table
     * @param matchSides which ships a match owns and who crews them
     * @param components the authoritative component index
     * @param allocation the authoritative power allocation
     * @param helm the Helm system, for the autopilot's words
     * @param engageAll ENGAGE ALL, for the words the Tactical console shows
     * @param claims the console claims, whose yielding ones end with a ship's computer
     * @return the runtime
     */
    public static LumenRuntime start(MinecraftServer server, LumenServerConfig config, ReplicatedShips ships,
            StationGateway gateway, StationPermissions permissions, MatchSideRegistry matchSides,
            ComponentRegistry components, PowerAllocationSystem allocation, HelmSystem helm,
            EngageAllAutomation engageAll, ConsoleClaims claims) {
        return start(server, config, ships, gateway, permissions, matchSides, components, allocation, helm, engageAll,
                claims, ship -> Optional.empty(), ship -> Optional.empty(), ship -> Optional.empty(),
                ship -> Optional.empty());
    }

    /**
     * Starts the ship computer with the views its later read tools answer from.
     *
     * @param server the server
     * @param config the server's Lumen switches
     * @param ships the Valkyrien Skies adapter
     * @param gateway the station gateway
     * @param permissions the role table
     * @param matchSides which ships a match owns and who crews them
     * @param components the authoritative component index
     * @param allocation the authoritative power allocation
     * @param helm the Helm system, for the autopilot's words
     * @param engageAll ENGAGE ALL, for the words the Tactical console shows
     * @param claims the console claims, whose yielding ones end with a ship's computer
     * @param warp each ship's warp progress, as her crew is told it
     * @param planet each ship's latest planet transition progress, as her crew was told it
     * @param scanner each ship's warp scanner picture (ADR-0186), as her crew are sent it
     * @param chase each ship's Helm chase page (ADR-0187), as her crew are sent it
     * @return the runtime
     */
    public static LumenRuntime start(MinecraftServer server, LumenServerConfig config, ReplicatedShips ships,
            StationGateway gateway, StationPermissions permissions, MatchSideRegistry matchSides,
            ComponentRegistry components, PowerAllocationSystem allocation, HelmSystem helm,
            EngageAllAutomation engageAll, ConsoleClaims claims,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    Optional<dev.voidcraft.model.warp.Warp.Progress>> warp,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    Optional<dev.voidcraft.model.planet.PlanetTransition.Progress>> planet,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    Optional<dev.voidcraft.contract.warp.WarpScanProjection>> scanner,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    Optional<dev.voidcraft.contract.warp.WarpChaseProjection>> chase) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(claims, "claims");
        ShipComputers computers = new ShipComputers(components, ComputerPowerPort.ofAllocation(allocation),
                config::enabled);
        OutageGrace grace = new OutageGrace(ship -> computers.statusOf(ship).availability().operational());
        ShipComputerSeats shipSeats = new ShipComputerSeats(gateway, new ShipComputerSeats.Ports() {
            @Override
            public Optional<ShipHandle> active(dev.voidcraft.model.ship.ShipKey ship) {
                var resolved = ships.directory().resolve(ship);
                var state = ships.directory().stateOf(ship);
                return resolved.isAvailable() && state.isAvailable()
                        && state.orElseThrow() == ShipLifecycleState.ACTIVE
                        ? Optional.of(resolved.orElseThrow()) : Optional.empty();
            }

            @Override
            public boolean computerOperational(dev.voidcraft.model.ship.ShipKey ship) {
                return grace.holds(ship);
            }
        });
        ServerLumenCallers callers = new ServerLumenCallers(server, ships, gateway, permissions, matchSides,
                computers, shipSeats, config::link);
        LumenService[] holder = new LumenService[1];
        AnnounceTool announce = new AnnounceTool(() -> holder[0]);
        LumenService service = new LumenService(callers, LumenBridge.outbound(), permissions, config::enabled)
                .reportFailuresTo((tool, failure) -> LOG.warn("ship computer tool {} failed", tool, failure))
                // The ship's seat journals what it submits under the ship's actor: this is the record of who asked.
                .reportActionsTo((caller, tool, arguments) -> LOG.info(
                        "ship computer of {} (ship#{}): {} ordered {} {}", caller.shipName(),
                        caller.ship().map(ship -> ship.value()).orElse(0L), caller.name(), tool, arguments.toJson()));
        holder[0] = service;
        BridgeStationBridge.installShipComputers(shipSeats);
        LumenRuntime runtime = new LumenRuntime(service, computers, shipSeats, announce, claims, callers, grace);
        // Each ship computer's seat has projections of its own, kept under its actor and its session: forgotten when it
        // closes, or ships coming and going would grow them for the server's life.
        shipSeats.onEnded(seat -> {
            runtime.seats.forget(seat.actor().value());
            runtime.seats.forget(seat.session().session());
            LOG.debug("ship computer seat for ship#{} closed", seat.ship().ship().value());
        });
        for (ComputerTool tool : new ReadTools(runtime.seats, helm::autopilotOf, engageAll::view).all()) {
            service.register(tool);
        }
        for (ComputerTool tool : new SystemReadTools(warp, planet, allocation::emergencyStatus)
                .withScanner(scanner).withChase(chase).all()) {
            service.register(tool);
        }
        for (ComputerTool tool : ConsoleTools.all()) {
            service.register(tool);
        }
        service.register(announce);
        LumenBridge.install(service, server);
        LOG.info("Lumen ship computer {} ({}), {}, {} tools",
                config.enabled() ? "enabled" : "switched off", config.source(),
                config.link() ? "answers anywhere aboard" : "answers only at a Computer Station or a console",
                service.descriptors().size());
        return runtime;
    }

    /** @return the tap every replication hook feeds */
    public SeatProjections seats() {
        return seats;
    }

    /** @return each ship's computer availability */
    public ShipComputers computers() {
        return computers;
    }

    /** @return each ship's own computer seat */
    public ShipComputerSeats shipSeats() {
        return shipSeats;
    }

    /**
     * Names a ship to her crew (ADR-0141 D4): the name a run built her under, for this server run.
     *
     * @param ship the ship
     * @param name her name
     */
    public void nameShip(dev.voidcraft.model.ship.ShipKey ship, String name) {
        callers.name(ship, name);
    }

    /** @return the server half's service */
    public LumenService service() {
        return service;
    }

    /**
     * Answers every action whose acknowledgement drained this tick.
     *
     * @param drained the drained acknowledgements
     * @param tick the pipeline's tick
     */
    public void observeDrain(List<CommandAcknowledgement> drained, TickStamp tick) {
        service.observeDrain(drained, tick);
    }

    /**
     * Times out stale actions, pushes status changes, returns the console claims of every ship whose computer stopped
     * working (ADR-0137 D1), and renews or closes each ship's computer seat.
     *
     * @param tick the pipeline's tick
     */
    public void tick(TickStamp tick) {
        service.tick(tick);
        grace.advance(tick.tick());
        // A moment's outage does not end what the computer holds for her crew (OutageGrace); a longer one does.
        claims.returnYieldingUnless(grace::holds, tick);
        shipSeats.tick(tick);
    }

    /**
     * Forgets a player who left. Their ship's computer keeps its seat and whatever it was ordered to do.
     *
     * @param actor the player
     */
    public void disconnect(ActorKey actor) {
        service.disconnect(actor);
        seats.forget(actor.value());
        announce.forget(actor);
    }

    /** Uninstalls this run's service from the transport. */
    public void stop() {
        LumenBridge.uninstall();
    }
}
