package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.computer.ConsoleTools;
import dev.voidcraft.adapter.fabric.computer.LumenBridge;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.computer.ComputerLinks;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenService;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.computer.ComputerPowerPort;
import dev.voidcraft.domain.computer.ShipComputers;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.station.ConsoleClaims;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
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
 * The ship computer's server half for one server run (ADR-0136): the availability resolver, the caller resolver, the
 * tool registry and the tap that lets read tools answer from what each seat was sent, composed in one place and
 * installed behind the transport's seam; and ADR-0137's shipboard links and the tick that returns the computer's
 * console claims when a ship's computer stops working.
 */
public final class LumenRuntime {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    private final LumenService service;
    private final SeatProjections seats = new SeatProjections();
    private final ShipComputers computers;
    private final AnnounceTool announce;
    private final ComputerLinks links;
    private final ConsoleClaims claims;
    private TickStamp lastTick = new TickStamp(1);

    private LumenRuntime(LumenService service, ShipComputers computers, AnnounceTool announce, ComputerLinks links,
            ConsoleClaims claims) {
        this.service = service;
        this.computers = computers;
        this.announce = announce;
        this.links = links;
        this.claims = claims;
    }

    /**
     * Composes and installs the ship computer for this run.
     *
     * @param server the live server
     * @param config the operator's switch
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
    public static LumenRuntime start(MinecraftServer server, LumenServerConfig config, VsShipAdapter ships,
            StationGateway gateway, StationPermissions permissions, MatchSideRegistry matchSides,
            ComponentRegistry components, PowerAllocationSystem allocation, HelmSystem helm,
            EngageAllAutomation engageAll, ConsoleClaims claims) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(claims, "claims");
        ShipComputers computers = new ShipComputers(components, ComputerPowerPort.ofAllocation(allocation),
                config::enabled);
        ComputerLinks links = new ComputerLinks(gateway, new ComputerLinks.Ports() {
            @Override
            public Optional<ShipHandle> carrying(dev.voidcraft.model.actor.ActorKey actor) {
                return LumenBridge.player(actor).filter(player -> player.isAlive() && !player.isRemoved())
                        .flatMap(ships::shipCarrying)
                        .flatMap(ship -> {
                            var resolved = ships.directory().resolve(ship);
                            return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
                        });
            }

            @Override
            public boolean computerOperational(dev.voidcraft.model.ship.ShipKey ship) {
                return computers.statusOf(ship).availability().operational();
            }
        }, config::link);
        ServerLumenCallers callers = new ServerLumenCallers(server, ships, gateway, permissions, matchSides,
                computers);
        callers.useLinks(links);
        LumenService[] holder = new LumenService[1];
        AnnounceTool announce = new AnnounceTool(() -> holder[0]);
        LumenService service = new LumenService(callers, LumenBridge.outbound(), permissions, config::enabled)
                .reportFailuresTo((tool, failure) -> LOG.warn("ship computer tool {} failed", tool, failure))
                .useLinks(links);
        holder[0] = service;
        BridgeStationBridge.installComputerLinks(links);
        LumenRuntime runtime = new LumenRuntime(service, computers, announce, links, claims);
        // Every link is a session of its own, whose projections the replication hooks keep under its id: forgotten
        // when it closes, or a player opening and closing links would grow them for the server's life.
        links.onEnded(link -> runtime.seats.forget(link.session().session()));
        for (ComputerTool tool : new ReadTools(runtime.seats, helm::autopilotOf, engageAll::view).all()) {
            service.register(tool);
        }
        for (ComputerTool tool : ConsoleTools.all()) {
            service.register(tool);
        }
        service.register(announce);
        LumenBridge.install(service, server);
        LOG.info("Lumen ship computer {} ({}), shipboard links {}, {} tools",
                config.enabled() ? "enabled" : "switched off", config.source(), config.link() ? "allowed" : "off",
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
     * Times out stale actions, pushes status changes, watches every link, and returns the console claims of every
     * ship whose computer stopped working (ADR-0137 D1).
     *
     * @param tick the pipeline's tick
     */
    public void tick(TickStamp tick) {
        lastTick = tick;
        service.tick(tick);
        links.tick(tick);
        claims.returnYieldingUnless(ship -> computers.statusOf(ship).availability().operational(), tick);
    }

    /** @return the shipboard links */
    public ComputerLinks links() {
        return links;
    }

    /**
     * Forgets a player who left.
     *
     * @param actor the player
     */
    public void disconnect(ActorKey actor) {
        links.disconnect(actor, lastTick);
        service.disconnect(actor);
        seats.forget(actor.value());
        announce.forget(actor);
    }

    /** Uninstalls this run's service from the transport. */
    public void stop() {
        LumenBridge.uninstall();
    }
}
