package dev.voidcraft.bootstrap.bugreport;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderLogTap;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderNetworking;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderTaps;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.bootstrap.weapon.FireResultReplicationHook;
import dev.voidcraft.contract.bugreport.BugRecorderCodec;
import dev.voidcraft.contract.bugreport.BugTraceEvent;
import dev.voidcraft.diagnostics.bugreport.ServerBugTrace;
import dev.voidcraft.diagnostics.bugreport.CollisionBugTrace;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The composition root's Bug Recorder (ADR-0159): it connects {@link ServerBugTrace} to the places the server
 * already decides things — {@link StationGateway#submit}, the drained acknowledgements, the fire-result delivery
 * sink and a console press reaching its console — and sends each recording player their own batches.
 *
 * <p>It observes and never decides: every hook runs after the decision it reports and its result is ignored.
 */
@CalledOn(ThreadRole.GAME)
public final class BugRecorderService {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/bug-recorder");
    private static final int SAMPLE_EVERY_TICKS = 20;
    private static final int MAX_SNAPSHOT_STATIONS = 16;

    private static BugRecorderLogTap logTap;

    private final MinecraftServer server;
    private final StationGateway gateway;
    private final Supplier<List<String>> spawned;
    private final ServerBugTrace trace = new ServerBugTrace();

    /**
     * @param server the running server
     * @param gateway the station boundary every command goes through
     * @param fireResults the fire-result sink
     * @param spawned what {@code ship spawned} would print, or nothing
     */
    public BugRecorderService(MinecraftServer server, StationGateway gateway, FireResultReplicationHook fireResults,
            Supplier<List<String>> spawned) {
        this.server = Objects.requireNonNull(server, "server");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.spawned = Objects.requireNonNull(spawned, "spawned");
        gateway.useSubmitObserver((envelope, acknowledgement, tick) -> {
            if (trace.anyRecording()) {
                trace.submitted(envelope, acknowledgement, gateway.session(envelope.session()), now());
            }
        });
        fireResults.useDeliveryObserver((player, ship, kind, result) -> {
            if (trace.anyRecording()) {
                trace.record(player.getUUID(), BugTraceEvent.builder("server.fire_result", now())
                        .put("kind", kind).put("ship", ship).put("result", result).build());
            }
        });
        BugRecorderTaps.use(new BugRecorderTaps.Tap() {
            @Override
            public boolean active() {
                return trace.anyRecording();
            }

            @Override
            public boolean pressed(ServerPlayer player, BridgeStationBlockEntity console, int buttonId,
                    StationRole page) {
                if (!trace.recording(player.getUUID())) {
                    return false;
                }
                trace.beginButton(player.getUUID(), BugTraceEvent.builder("server.button", now())
                        .put("button", buttonId)
                        .put("page", page)
                        .put("console", console.role())
                        .put("station", console.stationId().map(Object::toString).orElse("unbound"))
                        .put("ship", console.boundShip().map(Object::toString).orElse("none"))
                        .put("block", console.getBlockPos().toShortString()));
                return true;
            }

            @Override
            public void released() {
                trace.endButton();
            }
        });
        BugRecorderNetworking.use(this::control);
        synchronized (BugRecorderService.class) {
            if (logTap == null) {
                logTap = BugRecorderLogTap.attach("VoidcraftBugRecorderServer");
            }
        }
    }

    /** Whether a player is the integrated server's owner or a level-4 operator: the same rule as the dev suite. */
    static boolean authorized(MinecraftServer server, ServerPlayer player) {
        return server.isSingleplayerOwner(player.getGameProfile()) || player.hasPermissions(4);
    }

    private void control(ServerPlayer player, BugRecorderCodec.Control control) {
        UUID id = player.getUUID();
        trace.reauthorize(id, authorized(server, player));
        switch (control.op()) {
            case START -> {
                ServerBugTrace.Scope scope = control.value() == 1 ? ServerBugTrace.Scope.DETAILED
                        : ServerBugTrace.Scope.NORMAL;
                boolean started = trace.start(id, authorized(server, player), scope, now());
                LOG.info("bug recorder: {} started recording ({}); server trace {}", player.getGameProfile().getName(),
                        scope, started ? "granted" : "refused");
                if (started) {
                    trace.record(id, snapshot(player, "start"));
                }
                listen();
            }
            case STOP -> {
                trace.stop(id, now());
                LOG.info("bug recorder: {} stopped recording", player.getGameProfile().getName());
                listen();
            }
            case ACTION -> trace.action(id, control.value());
            case MARK -> {
                LOG.info("bug recorder: {} marked incident {}", player.getGameProfile().getName(), control.value());
                trace.record(id, snapshot(player, "mark " + control.value()));
            }
        }
    }

    /** The drained acknowledgements, the same list {@code StationCommandDiagnostics} reads. */
    public void drained(List<CommandAcknowledgement> drained) {
        if (trace.anyRecording()) {
            trace.drained(drained, now());
        }
    }

    /** Record collision lifecycle events for operators whose server trace is still authorized. */
    public void collision(ContactEpisodeBook.Event event) {
        if (!trace.anyRecording()) {
            return;
        }
        CollisionBugTrace.event(event, now()).ifPresent(this::recordAuthorizedCollision);
    }

    public void contactDamage(DamagePlan plan, ContactDamageRequest request) {
        if (trace.anyRecording()) {
            recordAuthorizedCollision(CollisionBugTrace.damage(plan, request, now()));
        }
    }

    private void recordAuthorizedCollision(BugTraceEvent event) {
        for (UUID id : trace.recordingPlayers()) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                trace.forget(id);
            } else if (trace.reauthorize(id, authorized(server, player))) {
                trace.record(id, event);
            }
        }
    }

    /** End of every server tick: log lines, a per-second tick sample, and each recording player's batch. */
    public void endTick() {
        if (!trace.anyRecording()) {
            trace.endTick();
            return;
        }
        long tick = now();
        List<UUID> recording = trace.recordingPlayers();
        if (logTap != null) {
            for (String line : logTap.drain()) {
                BugTraceEvent event = BugTraceEvent.builder("server.log", tick).put("line", line).build();
                recording.forEach(player -> trace.record(player, event));
            }
        }
        if (tick % SAMPLE_EVERY_TICKS == 0) {
            long[] times = server.tickTimes;
            long max = 0L;
            for (int index = 0; index < SAMPLE_EVERY_TICKS; index++) {
                max = Math.max(max, times[Math.floorMod((int) tick - index, times.length)]);
            }
            BugTraceEvent sample = BugTraceEvent.builder("server.tick", tick)
                    .put("mean_ms", String.format(Locale.ROOT, "%.2f", server.getAverageTickTime()))
                    .put("max_ms", String.format(Locale.ROOT, "%.2f", max / 1_000_000.0))
                    .put("players", server.getPlayerCount()).build();
            recording.forEach(player -> trace.record(player, sample));
        }
        trace.endTick();
        for (UUID player : trace.withQueued()) {
            ServerPlayer online = server.getPlayerList().getPlayer(player);
            if (online == null) {
                trace.forget(player);
                continue;
            }
            if (!trace.reauthorize(player, authorized(server, online))) {
                continue;
            }
            List<BugTraceEvent> batch = trace.nextBatch(player, tick);
            try {
                BugRecorderNetworking.send(online, batch);
            } catch (RuntimeException failed) {
                // A report must never cost a game tick: the batch is lost, the recording goes on.
                LOG.warn("bug recorder: could not send a trace batch to {}: {}", online.getGameProfile().getName(),
                        failed.toString());
            }
        }
        listen();
    }

    /** A player left. */
    public void disconnect(UUID player) {
        trace.forget(player);
        BugRecorderNetworking.forget(player);
        listen();
    }

    /** The server is stopping: every hook is removed. */
    public void shutdown() {
        BugRecorderTaps.use(BugRecorderTaps.Tap.NONE);
        BugRecorderNetworking.use((player, control) -> {
        });
        gateway.useSubmitObserver(StationGateway.SubmitObserver.NONE);
        if (logTap != null) {
            logTap.listen(false);
        }
    }

    private void listen() {
        if (logTap != null) {
            logTap.listen(!trace.recordingPlayers().isEmpty());
        }
    }

    private BugTraceEvent snapshot(ServerPlayer player, String why) {
        BugTraceEvent.Builder snapshot = BugTraceEvent.builder("server.snapshot", now())
                .put("why", why)
                .put("player", player.getGameProfile().getName())
                .put("dimension", player.level().dimension().location())
                .put("pos", String.format(Locale.ROOT, "%.2f %.2f %.2f", player.getX(), player.getY(), player.getZ()))
                .put("rot", String.format(Locale.ROOT, "%.1f %.1f", player.getYRot(), player.getXRot()))
                .put("gamemode", player.gameMode.getGameModeForPlayer().getName())
                .put("vehicle", player.getVehicle() == null ? "none"
                        : String.valueOf(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                                .getKey(player.getVehicle().getType())))
                .put("server_build", server.getServerModName() + " " + server.getServerVersion())
                .put("dedicated", server.isDedicatedServer())
                .put("players", server.getPlayerCount());
        List<String> sessions = new ArrayList<>();
        Set<dev.voidcraft.model.ship.ShipKey> ships = new LinkedHashSet<>();
        for (SessionKey key : gateway.sessionsOf(ActorKeys.fromUuid(player.getUUID()))) {
            Optional<StationSession> session = gateway.session(key);
            session.ifPresent(open -> {
                sessions.add(key + " " + open.role() + " " + open.station() + " " + open.ship() + " "
                        + open.state());
                ships.add(open.ship());
            });
        }
        snapshot.put("sessions", sessions.isEmpty() ? "none" : String.join("; ", sessions));
        List<String> stations = new ArrayList<>();
        for (dev.voidcraft.model.ship.ShipKey ship : ships) {
            for (StationDescriptor station : gateway.stationsOf(ship)) {
                if (stations.size() < MAX_SNAPSHOT_STATIONS) {
                    stations.add(station.ship() + " " + station.id() + " " + station.role() + " at " + station.cell());
                }
            }
        }
        snapshot.put("stations", stations.isEmpty() ? "none" : String.join("; ", stations));
        List<String> spawnedLines;
        try {
            spawnedLines = spawned.get();
        } catch (RuntimeException unavailable) {
            spawnedLines = List.of("unavailable: " + unavailable.getMessage());
        }
        snapshot.put("spawned", String.join("; ", spawnedLines));
        return snapshot.build();
    }

    private long now() {
        return server.getTickCount();
    }
}
