package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.LumenOutbound;
import dev.voidcraft.application.computer.LumenService;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.computer.ComputerAvailability;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The seam between the transport and the ship computer's server half (ADR-0136 D7), installed for one server run by
 * the composition root. The transport decodes; this hands the request to {@link LumenService} on the server thread
 * under the sender's authenticated identity; nothing here decides anything.
 */
public final class LumenBridge {

    private static final ComputerView DISABLED =
            new ComputerView(false, ComputerAvailability.DISABLED, 0, 0, 0, 0);

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    private static volatile LumenService service;
    private static volatile MinecraftServer server;
    private static volatile long lastFailureWarned = System.nanoTime() - 60_000_000_000L;

    private LumenBridge() {
    }

    /**
     * Installs this run's service.
     *
     * @param installedService the ship computer's server half
     * @param installedServer the live server
     */
    public static void install(LumenService installedService, MinecraftServer installedServer) {
        service = Objects.requireNonNull(installedService, "installedService");
        server = Objects.requireNonNull(installedServer, "installedServer");
    }

    /** Forgets this run's service. */
    public static void uninstall() {
        service = null;
        server = null;
    }

    /**
     * The transport back to players, for the service to use.
     *
     * @return the outbound port
     */
    public static LumenOutbound outbound() {
        return (actor, reply) -> player(actor).map(player -> LumenNetworking.send(player, reply)).orElse(false);
    }

    /**
     * An online player by their actor key.
     *
     * @param actor the actor
     * @return the player, when online in this run
     */
    public static Optional<ServerPlayer> player(ActorKey actor) {
        MinecraftServer live = server;
        if (live == null) {
            return Optional.empty();
        }
        for (ServerPlayer player : live.getPlayerList().getPlayers()) {
            if (ActorKeys.fromUuid(player.getUUID()).equals(actor)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }

    /**
     * Handles one decoded request on the server thread. With no service installed (Lumen switched off by the
     * operator) the sender is told so rather than met with silence.
     *
     * @param player the sender
     * @param request the request
     */
    static void handle(ServerPlayer player, LumenRequest request) {
        MinecraftServer running = player.getServer();
        if (player.hasDisconnected() || running == null
                || running.getPlayerList().getPlayer(player.getUUID()) != player) {
            // Queued on the network thread just before the player left: whatever it would add (a subscription, a
            // rate window) would outlive the disconnect that already cleaned up after them.
            return;
        }
        LumenService installed = service;
        if (installed == null) {
            if (request instanceof LumenRequest.Subscribe || request instanceof LumenRequest.Catalog) {
                LumenNetworking.send(player, new LumenReply.Status(DISABLED));
            } else if (request instanceof LumenRequest.Call call) {
                LumenNetworking.send(player, new LumenReply.Result(call.requestId(), call.tool(),
                        dev.voidcraft.model.computer.LumenToolStatus.DISABLED,
                        "{\"explanation\":\"The server's operator has switched the ship computer off.\"}"));
            } else if (request instanceof LumenRequest.Link) {
                LumenNetworking.send(player, new LumenReply.LinkState(false, "DISABLED"));
            }
            return;
        }
        long serverTick = running.getTickCount();
        try {
            installed.handle(ActorKeys.fromUuid(player.getUUID()), request,
                    BridgeStationBridge.simulationTick(serverTick));
        } catch (RuntimeException failed) {
            // A request nothing should throw on: the server's task queue would log it at ERROR with a stack trace,
            // as often as a client sends it. One warning a minute, and the request is dropped.
            long now = System.nanoTime();
            long last = lastFailureWarned;
            if (now - last >= 60_000_000_000L) {
                lastFailureWarned = now;
                LOG.warn("dropped a ship computer request from {} that failed: {}", player.getGameProfile().getName(),
                        failed.toString());
            }
        }
    }

}
