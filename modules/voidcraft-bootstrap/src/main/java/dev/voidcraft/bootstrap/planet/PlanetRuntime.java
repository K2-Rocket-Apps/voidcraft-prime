package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.planet.PlanetApproach;
import dev.voidcraft.domain.planet.PlanetTransferCoordinator;
import dev.voidcraft.domain.planet.PlanetTransferPorts;
import dev.voidcraft.domain.planet.PlanetTransforms;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Passenger;
import dev.voidcraft.model.planet.PlanetTransfer.PassengerKind;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.planet.AsyncPlanetJournal;
import dev.voidcraft.persistence.planet.FilePlanetJournal;
import dev.voidcraft.persistence.planet.PlanetBindingStore;
import dev.voidcraft.replication.space.SpaceSkyService.PlanetGeometry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import dev.voidcraft.adapter.fabric.planet.PlanetPlayers;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #39's planet transition prototype, composed on the running server.
 *
 * <p>It owns one {@link PlanetTransferCoordinator} and supplies its {@link PlanetTransferPorts} from the live world:
 * the hull census through the VS adapter's {@link ShipTransferPort}, verification digests of the ship's components,
 * power graph, cargo and crew roster, crew placement, a scoped save of the two worlds a transfer touched before its
 * receipt is written, and quarantine. It also watches the one admitted ship through the approach regions: in space
 * by {@link PlanetApproach#advance} against Earth's authoritative body frame, and on the surface by its chart height.
 *
 * <p>The transition is <b>staged</b>, not seamless: the native move is VS 2.4.11's dimension teleport and a client
 * crossing it sees the ordinary dimension-change screen. ADR-0163 records why and what a continuous handoff (#41)
 * would replace. Admission is developer-only ({@code -Dvoidcraft.devCommands=true}, permission 4); recovery of a
 * transfer a previous run left unresolved always runs.
 */
public final class PlanetRuntime implements PlanetTransferPorts {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/planet");
    /** The sky seed's Earth (ADR-0126): the only body the prototype binds. */
    public static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final TicketType<ChunkPos> TICKET = TicketType.create(
            "voidcraft_planet_transfer", Comparator.comparingLong(ChunkPos::toLong));
    private static final int MAX_TICKETS = 64;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final ShipTransferPort transfers;
    private final ComponentRegistry components;
    private final PowerNetworkSystem power;
    private final BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry;
    private final Path directory;
    private final PlanetBindingStore bindings;
    private final AsyncPlanetJournal journal;
    private final PlanetTransferCoordinator coordinator;
    private final Map<UUID, Arrival> arrivals = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    private static final int SETTLE_TICKS = 3;
    /** The hull census before admission has the same bound as every coordinator stage. */
    private static final int SURVEY_TICKS = 1_200;
    /**
     * Observations a digest may disagree for before it counts: seen live, the moved containers' block entities reach
     * the destination chunk a few ticks after its blocks, so the first census can read the hull without its cargo.
     */
    private static final int DIGEST_SETTLE_OBSERVATIONS = 40;
    private final Map<UUID, Integer> settling = new HashMap<>();

    private Watch watch;
    private Transfer transfer;
    private long allocationToken;
    private boolean quarantined;
    private boolean haltRequested;
    private String lastDiagnostic = "";
    private TickStamp now = new TickStamp(0);
    /**
     * Test-only fault point ({@code -Dvoidcraft.planet.faultPause=<stage>|SAVE_PARTIAL|SAVED}, honoured only with the
     * developer flag): once that stage is durable the coordinator stops advancing, or the server thread blocks at that
     * point of the scoped save, so a harness can {@code kill -KILL} the server exactly there.
     */
    private final String faultPause = Boolean.getBoolean("voidcraft.devCommands")
            ? System.getProperty("voidcraft.planet.faultPause", "") : "";
    private boolean faultReported;
    private final List<Long> transferTicks = new ArrayList<>();
    private final Metrics metrics = new Metrics();

    /**
     * A crew member who logged out aboard the watched ship: her UUID, ship, deck position and the dimension she was
     * saved in. A transfer carries her in its roster without an entity; when she next joins in a dimension her ship has
     * left, she is placed aboard, never duplicated.
     */
    private record Arrival(UUID player, ShipKey ship, ModelPoint local, DimensionKey dimension) { }

    /** The one admitted approach. */
    private static final class Watch {
        final ShipKey ship;
        final PlanetBinding binding;
        PlanetApproach.State space = PlanetApproach.State.idle();
        PlanetRegion region = PlanetRegion.SPACE;
        Watch(ShipKey ship, PlanetBinding binding) { this.ship = ship; this.binding = binding; }
    }

    /** What the runtime learned about the transfer in flight; nothing here is authoritative on its own. */
    private static final class Transfer {
        final ShipKey ship;
        final PlanetBinding binding;
        final Direction direction;
        ShipHandle handle;
        Id id;
        ShipTransferPort.Inspection survey;
        List<Passenger> passengers = List.of();
        Request request;
        BlockRegion extent;
        PlanetCensus source;
        PlanetCensus destination;
        final List<ChunkTicket> tickets = new ArrayList<>();
        final List<ChunkTicket> recoveryTickets = new ArrayList<>();
        boolean saved;
        int digestWaits;
        long surveyStarted = -1;
        long invokedAt = -1;
        long startedNanos = System.nanoTime();
        long invokedNanos;
        Transfer(ShipKey ship, PlanetBinding binding, Direction direction, ShipHandle handle) {
            this.ship = ship; this.binding = binding; this.direction = direction; this.handle = handle;
        }
    }

    private record ChunkTicket(ServerLevel level, ChunkPos pos) { }

    /** Measured per-stage costs, for {@code planet status} and the live rig's measurements. */
    private static final class Metrics {
        long transfers;
        long lastAdmitToInvokeTicks;
        long lastInvokeToTerminalTicks;
        long lastSaveNanos;
        long lastNativeNanos;
        long maxCensusCellsInTick;
        int cellsThisTick;
        long cellsTick = -1;
    }

    private PlanetRuntime(MinecraftServer server, VsShipAdapter ships, ComponentRegistry components,
            PowerNetworkSystem power, BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry, Path world) {
        this.server = server;
        this.ships = ships;
        this.transfers = ships.transfers();
        this.components = components;
        this.power = power;
        this.geometry = geometry;
        this.directory = world.resolve("voidcraft").resolve("planets");
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot create " + directory, failed);
        }
        this.bindings = new PlanetBindingStore(directory.resolve("bindings.dat"));
        UUID id = UUID.nameUUIDFromBytes(("voidcraft-planet-journal:" + server.getWorldData().worldGenOptions().seed())
                .getBytes(StandardCharsets.UTF_8));
        this.journal = new AsyncPlanetJournal(new FilePlanetJournal(directory.resolve("journal.dat")), id);
        this.coordinator = new PlanetTransferCoordinator(journal, this);
        loadArrivals();
    }

    /**
     * Composes the runtime and, before any ship can activate, takes over a transfer the last run left unresolved.
     *
     * @param server the server
     * @param ships the VS adapter
     * @param components the component registry
     * @param power the power networks
     * @param geometry a body's authoritative frame at a tick, from the space runtime
     * @param world the world directory
     * @return the runtime
     */
    public static PlanetRuntime start(MinecraftServer server, VsShipAdapter ships, ComponentRegistry components,
            PowerNetworkSystem power, BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry, Path world) {
        PlanetRuntime runtime = new PlanetRuntime(Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ships, "ships"), Objects.requireNonNull(components, "components"),
                Objects.requireNonNull(power, "power"), Objects.requireNonNull(geometry, "geometry"),
                Objects.requireNonNull(world, "world"));
        if (!runtime.journal.usable()) {
            // The pre-launch guard refuses an unreadable or newer journal before the world opens; reaching here means
            // it changed underneath. Nothing is admitted and nothing is rewritten.
            runtime.note("planet journal unusable at start: " + runtime.journal.fault());
            return runtime;
        }
        JournalState saved = runtime.journal.snapshot();
        if (saved.active().isPresent()) {
            var record = saved.active().orElseThrow();
            Manifest manifest = record.manifest();
            runtime.transfer = new Transfer(manifest.fenced().ship(), manifest.request().binding(),
                    manifest.request().direction(), manifest.fenced());
            runtime.transfer.id = manifest.request().id();
            runtime.transfer.request = manifest.request();
            runtime.transfer.passengers = manifest.passengers();
            runtime.coordinator.recover(saved);
            runtime.loadForRecovery(world, manifest);
            runtime.note("recovering transfer " + manifest.request().id().sequence() + " from " + record.stage()
                    + " for ship " + manifest.fenced().ship().value());
        }
        return runtime;
    }

    /**
     * After a restart Valkyrien Skies loads a ship only while a player is near her or her own chunks hold tickets,
     * and a hull parked at Earth's distance has neither: recovery's fence would wait for good. Her saved pose and
     * shipyard extent are read from VS's own save (read-only, {@code VsSavedTransfer}) and exactly her chunks are
     * ticketed in both worlds the transfer touches, ticking, so the engine loads her wherever she was saved. Bounded by
     * the prototype's four columns; released with the transfer's other tickets.
     */
    private void loadForRecovery(Path world, Manifest manifest) {
        var saved = new dev.voidcraft.adapter.vs.VsSavedTransfer().inspect(world, manifest.request().adapterBinding());
        if (saved.ship().isEmpty()) {
            note("recovery could not read the hull's saved pose (" + saved.state() + ", " + saved.diagnostic()
                    + "); it is loaded when a player comes near");
            return;
        }
        var ship = saved.ship().orElseThrow();
        transfer.extent = ship.extent();
        List<ChunkTicket> wanted = new ArrayList<>();
        for (DimensionKey dimension : List.of(manifest.request().source().frame().dimension(),
                manifest.request().destination().frame().dimension())) {
            levelOf(dimension).ifPresent(level -> {
                for (int cx = ship.extent().min().x() >> 4; cx <= ship.extent().max().x() >> 4; cx++) {
                    for (int cz = ship.extent().min().z() >> 4; cz <= ship.extent().max().z() >> 4; cz++) {
                        wanted.add(new ChunkTicket(level, new ChunkPos(cx, cz)));
                    }
                }
            });
        }
        WorldPoint at = ship.motion().frame().worldAnchor();
        levelOf(ship.motion().frame().dimension()).ifPresent(level -> wanted.add(new ChunkTicket(level,
                new ChunkPos(((int) Math.floor(at.x())) >> 4, ((int) Math.floor(at.z())) >> 4))));
        for (ChunkTicket ticket : wanted) {
            // Ticking (distance 1) at its own position: what VS's physics world and ship loading count.
            ticket.level().getChunkSource().addRegionTicket(TICKET, ticket.pos(), 1, ticket.pos());
            transfer.recoveryTickets.add(ticket);
        }
        note("recovery ticketed " + wanted.size() + " chunks for the hull saved in " + ship.motion().frame().dimension()
                + " at " + at);
    }

    /** False when the journal could not be read or written: nothing is admitted and recovery cannot run. */
    public boolean usable() {
        return journal.usable();
    }

    /** The adapter asks this before it promotes a ship: a ship named by an unresolved transfer stays fenced. */
    public boolean holds(ShipKey ship) {
        return transfer != null && transfer.ship.equals(ship);
    }

    /** Where a player was when she logged out, read once from her entity on the thread Fabric told us on. */
    private record Departure(UUID player, String name, DimensionKey dimension, WorldPoint at) { }

    private final java.util.concurrent.ConcurrentLinkedQueue<UUID> joins =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.concurrent.ConcurrentLinkedQueue<Departure> departures =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    /**
     * Refuses a login while ownership is quarantined, and queues the player for P8, where the Ship API's pose may be
     * read, to be placed aboard if her ship moved without her.
     */
    public void onJoin(ServerPlayer player) {
        if (quarantined) {
            PlanetPlayers.disconnect(player, "Voidcraft: a planet transfer is quarantined; see the log");
            return;
        }
        joins.add(player.getUUID());
    }

    /**
     * Fabric reports a disconnect on a network thread: only her identity and last position are taken here, and P8
     * decides on the server thread whether she logged out aboard the watched ship.
     */
    public void onDisconnect(ServerPlayer player) {
        ResourceLocation id = player.level().dimension().location();
        departures.add(new Departure(player.getUUID(), player.getGameProfile().getName(),
                new DimensionKey(id.getNamespace(), id.getPath()),
                new WorldPoint(player.getX(), player.getY(), player.getZ())));
    }

    private void handleDepartures() {
        Departure departure;
        while ((departure = departures.poll()) != null) {
            if (watch == null || quarantined) { continue; }
            Optional<ShipHandle> handle = ships.directory().resolve(watch.ship).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
            if (frame.isEmpty() || extent.isEmpty() || !departure.dimension().equals(frame.orElseThrow().dimension())) {
                continue;
            }
            ModelPoint local = frame.orElseThrow().toModel(departure.at());
            if (inside(extent.orElseThrow(), local)) {
                arrivals.put(departure.player(), new Arrival(departure.player(), watch.ship, local,
                        departure.dimension()));
                saveArrivals();
                note("crew " + departure.name() + " logged out aboard ship " + watch.ship.value());
            }
        }
    }

    private void handleJoins() {
        UUID joined;
        List<UUID> later = new ArrayList<>();
        while ((joined = joins.poll()) != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(joined);
            Arrival arrival = arrivals.get(joined);
            if (player == null || arrival == null) { continue; }
            if (holds(arrival.ship())) { later.add(joined); continue; } // Waits for its ship's transfer to resolve.
            Optional<ShipHandle> handle = ships.directory().resolve(arrival.ship()).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            if (frame.isEmpty()) { later.add(joined); continue; }
            arrivals.remove(joined);
            // Always aboard: her saved position may be in the right dimension and still nowhere near the hull, which
            // has crossed and come back without her.
            place(player, frame.orElseThrow(), arrival.local());
            note("placed returning crew " + player.getGameProfile().getName() + " aboard ship "
                    + arrival.ship().value() + " in " + frame.orElseThrow().dimension());
            saveArrivals();
        }
        joins.addAll(later);
    }

    // ------------------------------------------------------------------------------------------------------------
    // tick phases
    // ------------------------------------------------------------------------------------------------------------

    private boolean holding() {
        if (faultPause.isEmpty() || transfer == null || transfer.id == null) { return false; }
        boolean reached = journal.snapshot().active()
                .filter(record -> record.stage().name().equals(faultPause)).isPresent();
        if (reached && !faultReported) {
            faultReported = true;
            LOGGER.info("PLANET-FAULT-POINT {} durable for transfer {}; holding", faultPause, transfer.id.sequence());
        }
        return reached;
    }

    private void blockAt(String point) {
        if (!faultPause.equals(point)) { return; }
        LOGGER.info("PLANET-FAULT-POINT {} reached for transfer {}; blocking the server thread", point,
                transfer.id.sequence());
        while (true) {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** The whole server tick, measured by the composition root: kept for every tick a transfer is in flight. */
    public void recordWholeTick(long nanos) {
        if (transfer != null && transferTicks.size() < 20_000) { transferTicks.add(nanos); }
    }

    /** P0, after lifecycle reconciliation: allocation acknowledgements, then the coordinator's lifecycle work. */
    public void p0(TickStamp tick) {
        now = tick;
        if (holding()) { return; }
        if (allocationToken != 0) {
            for (var completion : journal.drain()) {
                if (completion.token() != allocationToken) { continue; }
                allocationToken = 0;
                if (!completion.durable() || transfer == null) {
                    note("planet transfer allocation was not durable: " + completion.fault());
                    transfer = null;
                    continue;
                }
                transfer.id = new Id(journal.snapshot().journal(), journal.snapshot().allocatedThrough());
            }
            return;
        }
        coordinator.advance(tick, System.nanoTime(), TickPhase.P0_RECONCILE_LIFECYCLE);
    }

    /** P8: approach classification, survey, then the coordinator's world work. */
    public void p8(TickStamp tick) {
        settle();
        handleDepartures();
        handleJoins();
        if (haltRequested || holding()) { return; }
        if (transfer == null) {
            observeApproach(tick);
        } else if (transfer.request == null && transfer.id != null) {
            survey(tick);
        }
        if (allocationToken == 0) {
            coordinator.advance(tick, System.nanoTime(), TickPhase.P8_COMMIT);
        }
    }

    /** P10: the coordinator's durable writes, then completion and containment. */
    public void p10(TickStamp tick) {
        if (holding()) { return; }
        if (allocationToken == 0) {
            coordinator.advance(tick, System.nanoTime(), TickPhase.P10_PERSIST_AND_PUBLISH);
        }
        if (transfer == null || transfer.id == null || transfer.request == null) { return; }
        var status = coordinator.status(transfer.id);
        if (status.fatalWorld() || journalSettled(Stage.QUARANTINED)) {
            if (!haltRequested) {
                haltRequested = true;
                note("planet transfer " + transfer.id.sequence() + (status.fatalWorld() ? " could not be contained ("
                        : " is quarantined (") + status.fault() + "); stopping the server with every file kept");
                server.halt(false);
            }
            return;
        }
        if (status.completed() && journal.snapshot().active().isEmpty()) {
            finish(status, tick);
        }
    }

    private static double percentile(List<Long> sorted, int percent) {
        int index = (int) Math.ceil(percent / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index))) / 1e6;
    }

    private static long fileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException absent) {
            return -1;
        }
    }

    private boolean journalSettled(Stage stage) {
        return journal.snapshot().active().filter(record -> record.stage() == stage).isPresent();
    }

    private void finish(PlanetTransferCoordinator.Status status, TickStamp tick) {
        Transfer done = transfer;
        var outcome = status.outcome().orElseThrow();
        metrics.transfers++;
        metrics.lastInvokeToTerminalTicks = done.invokedAt < 0 ? 0 : tick.tick() - done.invokedAt;
        note("planet transfer " + done.id.sequence() + " " + done.direction + " ended " + outcome
                + (status.fault() == Fault.NONE ? "" : " (" + status.fault() + ")") + " in "
                + (System.nanoTime() - done.startedNanos) / 1_000_000 + " ms");
        List<Long> sorted = new ArrayList<>(transferTicks);
        sorted.sort(null);
        if (!sorted.isEmpty()) {
            LOGGER.info("PLANET-TICKS transfer={} samples={} p50Ms={} p95Ms={} p99Ms={} maxMs={}", done.id.sequence(),
                    sorted.size(), percentile(sorted, 50), percentile(sorted, 95), percentile(sorted, 99),
                    sorted.get(sorted.size() - 1) / 1e6);
        }
        transferTicks.clear();
        LOGGER.info("PLANET-COST transfer={} direction={} outcome={} admitToInvokeTicks={} invokeToTerminalTicks={} "
                + "nativeMs={} scopedSaveMs={} journalBytes={} wallMs={}", done.id.sequence(), done.direction, outcome,
                metrics.lastAdmitToInvokeTicks, metrics.lastInvokeToTerminalTicks, metrics.lastNativeNanos / 1e6,
                metrics.lastSaveNanos / 1e6, fileSize(directory.resolve("journal.dat")),
                (System.nanoTime() - done.startedNanos) / 1e6);
        transfer = null;
        if (watch != null && watch.ship.equals(done.ship) && outcome != PlanetTransfer.Outcome.DESTINATION) {
            // A refused or cancelled crossing is not retried by itself: the approach must be admitted again.
            note("approach of ship " + done.ship.value() + " stood down after " + outcome + ": " + lastDiagnostic);
            watch = null;
        }
        if (watch != null && watch.ship.equals(done.ship)) {
            if (outcome == PlanetTransfer.Outcome.DESTINATION) {
                if (done.direction == Direction.DESCEND) {
                    watch.region = PlanetRegion.UPPER_ORBIT;
                    tellCrew(done.ship, "Captured by Earth: upper orbit, flying relative to the planet");
                } else {
                    // Released with her own (pilot) velocity and none of Earth's carry, Earth's spin sweeps the face
                    // back over a slow hull within seconds. A completed ascent therefore ends the approach rather
                    // than re-capturing her; flying away from a moving body is #41's approach controller.
                    tellCrew(done.ship, "Released from Earth's orbit into space");
                    note("approach of ship " + done.ship.value() + " complete; admit it again to approach");
                    watch = null;
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // approach
    // ------------------------------------------------------------------------------------------------------------

    private void observeApproach(TickStamp tick) {
        if (watch == null || quarantined || !journal.usable()) { return; }
        Optional<ShipHandle> handle = ships.directory().resolve(watch.ship).value();
        if (handle.isEmpty() || ships.directory().stateOf(watch.ship).value()
                .filter(ShipLifecycleState.ACTIVE::equals).isEmpty()) { return; }
        Optional<ShipFrame> frame = ships.state().frameOf(handle.orElseThrow()).value();
        if (frame.isEmpty()) { return; }
        DimensionKey dimension = frame.orElseThrow().dimension();
        if (dimension.equals(watch.binding.surface())) {
            double height = frame.orElseThrow().worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y;
            PlanetRegion previous = watch.region == PlanetRegion.SPACE ? PlanetRegion.UPPER_ORBIT : watch.region;
            PlanetRegion next = PlanetApproach.surfaceRegion(watch.binding, previous, height);
            if (next == PlanetRegion.SPACE) {
                begin(handle.orElseThrow(), Direction.ASCEND);
            } else if (next != watch.region) {
                watch.region = next;
                tellCrew(watch.ship, regionLine(next));
            }
            return;
        }
        if (!dimension.equals(SPACE)) { return; }
        Optional<PlanetGeometry> body = geometry.apply(watch.binding.body(), tick.tick());
        if (body.isEmpty()) { return; }
        var step = PlanetApproach.advance(watch.space, new PlanetApproach.Sample(watch.binding,
                body.orElseThrow().frame(), dimension, frame.orElseThrow().worldAnchor(), true), tick.tick());
        watch.space = step.state();
        for (var event : step.events()) {
            if (event.kind() == PlanetApproach.Kind.CAPTURE) {
                begin(handle.orElseThrow(), Direction.DESCEND);
                return;
            }
        }
    }

    private static String regionLine(PlanetRegion region) {
        return switch (region) {
            case UPPER_ORBIT -> "Upper orbit";
            case LOW_ORBIT -> "Low orbit";
            case ATMOSPHERE -> "Entering the atmosphere";
            case SURFACE -> "Surface approach: below 512 m";
            case SPACE -> "Space";
        };
    }

    private void begin(ShipHandle handle, Direction direction) {
        if (transfer != null || allocationToken != 0) { return; }
        JournalState current = journal.snapshot();
        JournalState next;
        try {
            next = current.allocate();
        } catch (IllegalStateException refused) {
            note("planet transfer not admitted: " + refused.getMessage());
            return;
        }
        var submission = journal.submit(next, current.generation());
        if (!submission.accepted()) {
            note("planet transfer allocation refused: " + submission.fault());
            return;
        }
        allocationToken = submission.token();
        transfer = new Transfer(handle.ship(), watch.binding, direction, handle);
        note("planet transfer " + direction + " admitted for ship " + handle.ship().value());
    }

    /** P8 before submission: the hull census within its per-tick cap, then the roster, then the request. */
    private void survey(TickStamp tick) {
        Transfer t = transfer;
        if (t.surveyStarted < 0) { t.surveyStarted = tick.tick(); }
        if (tick.tick() - t.surveyStarted > SURVEY_TICKS) {
            abandon("hull census did not finish within " + SURVEY_TICKS + " ticks; refused before admission");
            return;
        }
        ShipTransferPort.Inspection inspection = transfers.inspect(t.id, t.handle, WorkBudget.standard(), tick);
        countCells(inspection.usage().cells(), tick);
        if (inspection.progress() == Progress.PENDING) { return; }
        if (inspection.progress() == Progress.REFUSED || inspection.motion().isEmpty()
                || inspection.extent().isEmpty()) {
            abandon("hull refused before admission: " + inspection.fault() + " (" + inspection.hullBlocks()
                    + " blocks, " + inspection.occupiedColumns() + " columns)");
            return;
        }
        Motion source = inspection.motion().orElseThrow();
        Optional<List<Passenger>> roster = roster(source.frame(), inspection.extent().orElseThrow());
        if (roster.isEmpty()) { return; }
        Optional<PlanetGeometry> body = geometry.apply(t.binding.body(), tick.tick());
        if (body.isEmpty()) {
            abandon("Earth's body frame is unavailable");
            return;
        }
        Motion destination;
        SurfaceMotion relative;
        try {
            if (t.direction == Direction.DESCEND) {
                relative = PlanetTransforms.captureAssisted(t.binding, body.orElseThrow().frame(), source, false);
                destination = new Motion(PlanetTransforms.surfaceFrame(t.binding, relative),
                        relative.linearVelocity(), relative.angularVelocity());
            } else {
                relative = onSurface(t.binding, source);
                destination = PlanetTransforms.releaseAssisted(t.binding, body.orElseThrow().frame(), relative);
            }
        } catch (IllegalArgumentException outside) {
            abandon("no mapped destination: " + outside.getMessage());
            return;
        }
        t.survey = inspection;
        t.extent = inspection.extent().orElseThrow();
        t.passengers = roster.orElseThrow();
        t.request = new Request(t.id, t.handle, inspection.adapterBinding(), t.binding, t.direction, source,
                destination, relative, tick.tick());
        var submitted = coordinator.submit(t.request);
        if (!submitted.accepted()) {
            abandon("coordinator refused the request: " + submitted.fault());
        }
    }

    private void abandon(String why) {
        note(why);
        if (transfer != null && transfer.id != null) { transfers.release(transfer.id); }
        releaseTickets(transfer);
        transfer = null;
        watch = null;
    }

    /** A surface pose as the chart pose the release transform reads; the chart's axes are the world's. */
    private static SurfaceMotion onSurface(PlanetBinding binding, Motion motion) {
        WorldPoint at = motion.frame().worldAnchor();
        PlanetAddress address = binding.addressAt(motion.frame().dimension(), at).orElseThrow(
                () -> new IllegalArgumentException("ship is outside every mapped face region"));
        return new SurfaceMotion(address, at.y() - PlanetBinding.SURFACE_DATUM_Y, motion.frame().modelAnchor(),
                motion.frame().rotation(), motion.linearVelocity(), motion.angularVelocity(),
                VelocityPolicy.ASSISTED_PILOT);
    }

    /**
     * Every player standing in the hull's envelope, by UUID and ship-local position. A seated player, a non-player
     * entity, or more than {@link PlanetTransfer#MAX_PASSENGERS} refuses the transfer by name before any mutation.
     */
    private Optional<List<Passenger>> roster(ShipFrame frame, BlockRegion extent) {
        ServerLevel level = levelOf(frame.dimension()).orElse(null);
        if (level == null) { abandon("source level unavailable"); return Optional.empty(); }
        AABB world = worldBox(frame, extent).inflate(2);
        List<Passenger> passengers = new ArrayList<>();
        for (Entity entity : level.getEntities((Entity) null, world, e -> true)) {
            ModelPoint local = frame.toModel(new WorldPoint(entity.getX(), entity.getY(), entity.getZ()));
            if (!inside(extent, local)) { continue; }
            if (!(entity instanceof ServerPlayer player)) {
                abandon("unsupported passenger " + BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())
                        + " aboard: the prototype moves players only");
                return Optional.empty();
            }
            if (player.isPassenger()) {
                abandon("player " + player.getGameProfile().getName() + " is seated: stand up before the transfer");
                return Optional.empty();
            }
            passengers.add(new Passenger(player.getUUID(), PassengerKind.PLAYER, local, Optional.empty()));
        }
        AABB yard = new AABB(extent.min().x(), extent.min().y(), extent.min().z(), extent.max().x() + 1,
                extent.max().y() + 1, extent.max().z() + 1);
        // Valkyrien Skies maps an entity query in shipyard coordinates onto the hull's world box, so the crew standing
        // aboard answer it too; they are the roster above. Anything else there is an unsupported passenger.
        List<Entity> inYard = level.getEntities((Entity) null, yard, e -> !(e instanceof ServerPlayer));
        if (!inYard.isEmpty()) {
            Entity first = inYard.get(0);
            abandon(inYard.size() + " entities occupy the hull's shipyard region, first "
                    + BuiltInRegistries.ENTITY_TYPE.getKey(first.getType()) + " " + first.getName().getString() + " at "
                    + first.position() + ": the prototype refuses rather than leave them");
            return Optional.empty();
        }
        for (Arrival absent : arrivals.values()) {
            if (absent.ship().equals(transfer.ship) && server.getPlayerList().getPlayer(absent.player()) == null) {
                passengers.add(new Passenger(absent.player(), PassengerKind.PLAYER, absent.local(), Optional.empty()));
            }
        }
        if (passengers.size() > PlanetTransfer.MAX_PASSENGERS) {
            abandon("more than " + PlanetTransfer.MAX_PASSENGERS + " passengers aboard");
            return Optional.empty();
        }
        passengers.sort(Comparator.comparing(Passenger::id));
        return Optional.of(List.copyOf(passengers));
    }

    private static boolean inside(BlockRegion extent, ModelPoint local) {
        return local.x() >= extent.min().x() - 1 && local.x() <= extent.max().x() + 2
                && local.y() >= extent.min().y() - 1 && local.y() <= extent.max().y() + 4
                && local.z() >= extent.min().z() - 1 && local.z() <= extent.max().z() + 2;
    }

    private static AABB worldBox(ShipFrame frame, BlockRegion extent) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint p = frame.toWorld(new ModelPoint(
                    (corner & 1) == 0 ? extent.min().x() : extent.max().x() + 1,
                    (corner & 2) == 0 ? extent.min().y() : extent.max().y() + 1,
                    (corner & 4) == 0 ? extent.min().z() : extent.max().z() + 1));
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    // ------------------------------------------------------------------------------------------------------------
    // PlanetTransferPorts
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public Preparation prepare(Request request, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        if (t == null || t.survey == null || !request.equals(t.request)) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CONFLICT);
        }
        Manifest manifest = new Manifest(request, journal.fingerprint(request), request.expected(),
                t.survey.hullBlocks(), t.survey.occupiedColumns(), t.survey.hullFingerprint(), t.passengers, List.of());
        if (budget.cells() == 0) {
            return new Preparation(Progress.PENDING, Optional.of(manifest), Usage.none(), Fault.NONE);
        }
        Fault clear = destinationClear(request, request.destination());
        if (clear != Fault.NONE) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), clear);
        }
        int newChunks = ticketCensusChunks(t, budget);
        if (newChunks < 0) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CAPACITY);
        }
        boolean loaded = t.tickets.size() == censusChunks(t).size();
        return new Preparation(loaded ? Progress.READY : Progress.PENDING, Optional.of(manifest),
                new Usage(0, newChunks, t.tickets.size()), Fault.NONE);
    }

    /**
     * Never clears a landing site. A surface destination above the world's build height cannot hold a block, so it is
     * clear without loading anything; one below it is refused, because the prototype's capture height is 46,400 m and
     * a lower one would need the bounded obstruction walk #41 owns. A space destination overlapping the space
     * dimension's build band, where content can stand, is refused the same way.
     */
    private Fault destinationClear(Request request, Motion destination) {
        Optional<ServerLevel> level = levelOf(destination.frame().dimension());
        if (level.isEmpty()) {
            lastDiagnostic = "destination dimension " + destination.frame().dimension() + " is unavailable";
            return Fault.UNKNOWN;
        }
        AABB box = worldBox(destination.frame(), transfer.extent);
        if (request.direction() == Direction.DESCEND) {
            if (box.minY <= level.orElseThrow().getMaxBuildHeight()) {
                lastDiagnostic = "surface destination is within the build height; refused rather than cleared";
                return Fault.CONFLICT;
            }
            return Fault.NONE;
        }
        ServerLevel space = level.orElseThrow();
        // Space content (stations, rocks, wrecks) can only stand inside the build band. A destination wholly above or
        // below it cannot meet a block; one that overlaps it is refused rather than walked, which is #41's work.
        if (box.maxY >= space.getMinBuildHeight() && box.minY <= space.getMaxBuildHeight()) {
            lastDiagnostic = "space destination overlaps the space dimension's build band; refused rather than cleared";
            return Fault.CONFLICT;
        }
        return Fault.NONE;
    }

    private List<ChunkTicket> censusChunks(Transfer t) {
        List<ChunkTicket> wanted = new ArrayList<>();
        for (DimensionKey dimension : List.of(t.request.source().frame().dimension(),
                t.request.destination().frame().dimension())) {
            ServerLevel level = levelOf(dimension).orElse(null);
            if (level == null) { continue; }
            for (int cx = t.extent.min().x() >> 4; cx <= t.extent.max().x() >> 4; cx++) {
                for (int cz = t.extent.min().z() >> 4; cz <= t.extent.max().z() >> 4; cz++) {
                    wanted.add(new ChunkTicket(level, new ChunkPos(cx, cz)));
                }
            }
        }
        return wanted;
    }

    /** At most one new transfer-owned chunk ticket a tick, and never more than 64 in all. */
    private int ticketCensusChunks(Transfer t, WorkBudget budget) {
        List<ChunkTicket> wanted = censusChunks(t);
        if (wanted.size() > Math.min(MAX_TICKETS, budget.totalTickets())) { return -1; }
        for (ChunkTicket ticket : wanted) {
            if (t.tickets.contains(ticket)) { continue; }
            if (budget.newChunks() == 0) { return 0; }
            ticket.level().getChunkSource().addRegionTicket(TICKET, ticket.pos(), 0, ticket.pos());
            t.tickets.add(ticket);
            return 1;
        }
        return 0;
    }

    private void releaseTickets(Transfer t) {
        if (t == null) { return; }
        for (ChunkTicket ticket : t.recoveryTickets) {
            ticket.level().getChunkSource().removeRegionTicket(TICKET, ticket.pos(), 1, ticket.pos());
        }
        t.recoveryTickets.clear();
        for (ChunkTicket ticket : t.tickets) {
            ticket.level().getChunkSource().removeRegionTicket(TICKET, ticket.pos(), 0, ticket.pos());
        }
        t.tickets.clear();
    }

    @Override
    public Fence fence(Manifest manifest, boolean recovery, TickStamp tick) {
        Transfer t = transfer;
        if (recovery) {
            Optional<ShipHandle> live = transfers.handleOf(manifest.fenced().ship());
            if (live.isEmpty()) {
                // Not discovered yet after boot; it cannot activate while holds() keeps it from promotion.
                return new Fence(manifest.request().id(), Progress.PENDING, manifest.fenced(), Fault.NONE);
            }
            t.handle = live.orElseThrow();
        }
        var fence = transfers.fence(manifest.request().id(), t.handle, manifest.fenced().epoch(), recovery, tick);
        if (fence.progress() == Progress.READY) { t.handle = fence.handle(); }
        return fence;
    }

    @Override
    public Preparation checkpoint(Manifest manifest, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        long generation = manifest.fenced().epoch().value();
        Optional<ServerLevel> source = levelOf(manifest.request().source().frame().dimension());
        if (source.isEmpty()) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.UNKNOWN);
        }
        List<Checkpoint> checkpoints = new ArrayList<>();
        checkpoints.add(digestCheckpoint("components", generation, manifest.fenced().ship(), componentDigest(t.ship)));
        checkpoints.add(digestCheckpoint("power", generation, manifest.fenced().ship(), powerDigest(t.ship)));
        Optional<String> cargo = cargoDigest(source.orElseThrow(), t.extent);
        if (cargo.isEmpty()) {
            return new Preparation(Progress.PENDING, Optional.empty(), Usage.none(), Fault.NONE);
        }
        checkpoints.add(digestCheckpoint("cargo", generation, manifest.fenced().ship(), cargo.orElseThrow()));
        Manifest updated = new Manifest(manifest.request(), manifest.requestFingerprint(), manifest.fenced(),
                manifest.hullBlocks(), manifest.occupiedColumns(), manifest.hullFingerprint(), manifest.passengers(),
                checkpoints);
        return new Preparation(Progress.READY, Optional.of(updated), Usage.none(), Fault.NONE);
    }

    private static Checkpoint digestCheckpoint(String participant, long generation, ShipKey ship, String digest) {
        return new Checkpoint(participant, generation, participant + "/" + ship.value(),
                new Bytes(digest.getBytes(StandardCharsets.US_ASCII)));
    }

    @Override
    public Completion ready(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
        Id id = manifest.request().id();
        Fault clear = destinationClear(manifest.request(), manifest.request().destination());
        if (clear != Fault.NONE) { return new Completion(id, handle, Progress.REFUSED, Usage.none(), clear); }
        for (Passenger passenger : manifest.passengers()) {
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null && arrivals.containsKey(passenger.id())) { continue; } // Offline crew: placed on join.
            if (player == null || player.isPassenger() || !levelKey(player.level()).equals(
                    manifest.request().source().frame().dimension())) {
                lastDiagnostic = "a rostered crew member left, sat down or changed dimension before the move";
                return new Completion(id, handle, Progress.REFUSED, Usage.none(), Fault.CONFLICT);
            }
        }
        return new Completion(id, handle, transfer.tickets.size() == censusChunks(transfer).size()
                ? Progress.READY : Progress.PENDING, Usage.none(), Fault.NONE);
    }

    @Override
    public Invocation invocation(Manifest manifest, ShipHandle handle, TickStamp tick) {
        Transfer t = transfer;
        var inspection = transfers.inspect(manifest.request().id(), handle, WorkBudget.cachedOnly(), tick);
        Motion source = inspection.motion().orElseThrow(() -> new IllegalStateException("fenced hull has no pose"));
        PlanetGeometry body = geometry.apply(t.binding.body(), tick.tick()).orElseThrow();
        Motion destination;
        if (t.direction == Direction.DESCEND) {
            SurfaceMotion relative = PlanetTransforms.captureAssisted(t.binding, body.frame(), source, false);
            destination = new Motion(PlanetTransforms.surfaceFrame(t.binding, relative), relative.linearVelocity(),
                    relative.angularVelocity());
        } else {
            destination = PlanetTransforms.releaseAssisted(t.binding, body.frame(), onSurface(t.binding, source));
        }
        return new Invocation(manifest, handle, source, destination, tick.tick());
    }

    @Override
    public Invoked moveOnce(Invocation invocation) {
        Transfer t = transfer;
        t.invokedAt = invocation.bodyTick();
        metrics.lastAdmitToInvokeTicks = invocation.bodyTick() - invocation.manifest().request().bodyTick();
        LOGGER.info("PLANET-MOTION transfer={} invoke source={} destination={}", invocation.manifest().request().id()
                .sequence(), invocation.source(), invocation.destination());
        long started = System.nanoTime();
        Invoked invoked;
        try {
            invoked = transfers.moveOnce(invocation, new TickStamp(invocation.bodyTick()));
        } finally {
            metrics.lastNativeNanos = System.nanoTime() - started;
            t.invokedNanos = metrics.lastNativeNanos;
        }
        // In the move's own tick, destination first. Seen under a real SIGKILL: the cleared source shipyard reached
        // disk before a later save, and the hull was on disk in neither world. Saving now leaves her at the
        // destination or in both (which recovery quarantines), never in neither; observation still proves which.
        if (invoked.fault() == Fault.NONE) { scopedSave(invocation.manifest()); }
        return invoked;
    }

    @Override
    public OwnershipEvidence observe(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        Id id = manifest.request().id();
        var inspection = transfers.inspect(id, handle, WorkBudget.cachedOnly(), tick);
        if (t.extent == null) {
            t.extent = inspection.extent().orElse(null);
        }
        DimensionKey from = manifest.request().source().frame().dimension();
        DimensionKey to = manifest.request().destination().frame().dimension();
        Optional<ServerLevel> sourceLevel = levelOf(from);
        Optional<ServerLevel> destinationLevel = levelOf(to);
        if (inspection.motion().isEmpty() || t.extent == null || sourceLevel.isEmpty() || destinationLevel.isEmpty()) {
            return incomplete(manifest, handle, tick, Usage.none());
        }
        if (t.tickets.isEmpty()) {
            // After a restart nothing holds the census chunks yet: this request's own tickets, one a tick.
            int added = ticketCensusChunks(t, WorkBudget.standard());
            return incomplete(manifest, handle, tick, new Usage(0, Math.max(0, added), t.tickets.size()));
        }
        int newChunks = 0;
        if (t.tickets.size() < censusChunks(t).size()) {
            newChunks = Math.max(0, ticketCensusChunks(t, WorkBudget.standard()));
        }
        if (t.source == null) { t.source = new PlanetCensus(sourceLevel.orElseThrow(), t.extent); }
        if (t.destination == null) { t.destination = new PlanetCensus(destinationLevel.orElseThrow(), t.extent); }
        int cells = 0;
        int allowance = Math.min(budget.cells(), 128);
        cells += t.source.advance(allowance);
        cells += t.destination.advance(allowance - cells);
        countCells(cells, tick);
        Usage usage = new Usage(cells, newChunks, t.tickets.size());
        if (!t.source.complete() || !t.destination.complete()) {
            return incomplete(manifest, handle, tick, usage);
        }
        DimensionKey engineDimension = inspection.motion().orElseThrow().frame().dimension();
        Ownership engine = engineDimension.equals(from) ? Ownership.SOURCE
                : engineDimension.equals(to) ? Ownership.DESTINATION : Ownership.UNKNOWN;
        boolean atSource = t.source.blocks() > 0;
        boolean atDestination = t.destination.blocks() > 0;
        Ownership storage;
        ServerLevel holder;
        if (atSource && atDestination) {
            storage = Ownership.BOTH; holder = null;
        } else if (!atSource && !atDestination) {
            storage = Ownership.ABSENT; holder = null;
        } else {
            holder = atSource ? sourceLevel.orElseThrow() : destinationLevel.orElseThrow();
            PlanetCensus census = atSource ? t.source : t.destination;
            storage = census.fingerprint().equals(manifest.hullFingerprint())
                    ? (atSource ? Ownership.SOURCE : Ownership.DESTINATION) : Ownership.PARTIAL;
        }
        Map<String, Long> generations = new HashMap<>();
        // Before CHECKPOINTING there is no cargo checkpoint: the move was never armed, so nothing can have moved.
        boolean cargoVerified = manifest.checkpoints().stream().noneMatch(c -> c.participant().equals("cargo"));
        for (Checkpoint checkpoint : manifest.checkpoints()) {
            String expected = new String(checkpoint.payload().copy(), StandardCharsets.US_ASCII);
            Optional<String> actual = switch (checkpoint.participant()) {
                case "components" -> Optional.of(componentDigest(t.ship));
                case "power" -> Optional.of(powerDigest(t.ship));
                case "cargo" -> holder == null ? Optional.empty() : cargoDigest(holder, t.extent);
                default -> Optional.empty();
            };
            if (actual.filter(expected::equals).isPresent()) {
                generations.put(checkpoint.participant(), checkpoint.generation());
                if (checkpoint.participant().equals("cargo")) { cargoVerified = true; }
            } else {
                lastDiagnostic = "checkpoint " + checkpoint.participant() + " does not match after the move"
                        + (checkpoint.participant().equals("cargo")
                                ? " (" + lastCargoLines + " filled slots read)" : "");
            }
        }
        boolean rosterVerified = rosterAccountedFor(manifest);
        boolean settled = generations.size() == manifest.checkpoints().size();
        if (!settled && (storage == Ownership.SOURCE || storage == Ownership.DESTINATION)
                && t.digestWaits++ < DIGEST_SETTLE_OBSERVATIONS) {
            // Bounded: the coordinator's stage deadline still applies, and a mismatch that persists is quarantined.
            t.source = null;
            t.destination = null;
            return incomplete(manifest, handle, tick, usage);
        }
        LOGGER.info("PLANET-EVIDENCE transfer={} engine={} storage={} sourceBlocks={} destinationBlocks={} "
                + "generations={} cargo={} roster={} observed={}", id.sequence(), engine, storage, t.source.blocks(),
                t.destination.blocks(), generations, cargoVerified, rosterVerified, inspection.motion().orElseThrow());
        // Clear the censuses so a later observation reads the world afresh rather than trusting this one.
        t.source = null;
        t.destination = null;
        return new OwnershipEvidence(id, handle, manifest.request().adapterBinding(), engine, storage, tick.tick(),
                generations, cargoVerified, rosterVerified, true, usage);
    }

    private OwnershipEvidence incomplete(Manifest manifest, ShipHandle handle, TickStamp tick, Usage usage) {
        return new OwnershipEvidence(manifest.request().id(), handle, manifest.request().adapterBinding(),
                Ownership.UNKNOWN, Ownership.UNKNOWN, tick.tick(), Map.of(), false, false, false, usage);
    }

    /**
     * Every rostered player is accounted for: online once in the source or destination world, or offline (one saved
     * entity, owed a placement by placeCrew). It proves no player entity was lost or copied; placement comes after.
     */
    private boolean rosterAccountedFor(Manifest manifest) {
        DimensionKey from = manifest.request().source().frame().dimension();
        DimensionKey to = manifest.request().destination().frame().dimension();
        for (Passenger passenger : manifest.passengers()) {
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null) { continue; } // Offline: one saved entity; placeCrew owes her a placement aboard.
            DimensionKey at = levelKey(player.level());
            if (player.isRemoved() || !at.equals(from) && !at.equals(to)) { return false; }
        }
        return true;
    }

    @Override
    public Completion placeCrew(Manifest manifest, ShipHandle handle, Ownership owner, WorkBudget budget,
            TickStamp tick) {
        Id id = manifest.request().id();
        if (owner != Ownership.DESTINATION) {
            return new Completion(id, handle, Progress.READY, Usage.none(), Fault.NONE);
        }
        var inspection = transfers.inspect(id, handle, WorkBudget.cachedOnly(), tick);
        if (inspection.motion().isEmpty()) {
            return new Completion(id, handle, Progress.PENDING, Usage.none(), Fault.NONE);
        }
        ShipFrame frame = inspection.motion().orElseThrow().frame();
        boolean wroteArrival = false;
        for (Passenger passenger : manifest.passengers()) {
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null) {
                // Offline: placed aboard when she next joins (onJoin), never duplicated by a second entity.
                Arrival owed = new Arrival(passenger.id(), manifest.fenced().ship(), passenger.localPosition(),
                        manifest.request().source().frame().dimension());
                if (!owed.equals(arrivals.put(passenger.id(), owed))) { wroteArrival = true; }
                continue;
            }
            if (levelKey(player.level()).equals(frame.dimension())) { continue; } // Already placed (idempotent).
            place(player, frame, passenger.localPosition());
        }
        if (wroteArrival) { saveArrivals(); }
        return new Completion(id, handle, Progress.READY, Usage.none(), Fault.NONE);
    }

    private void place(ServerPlayer player, ShipFrame frame, ModelPoint local) {
        ServerLevel level = levelOf(frame.dimension()).orElseThrow();
        WorldPoint at = frame.toWorld(local);
        dev.voidcraft.adapter.vs.VsEntityDragging.forget(player);
        player.teleportTo(level, at.x(), at.y(), at.z(), player.getYRot(), player.getXRot());
        player.setDeltaMovement(0, 0, 0);
        dev.voidcraft.adapter.vs.VsEntityDragging.forget(player);
        settling.put(player.getUUID(), SETTLE_TICKS);
    }

    /** A placed player's drag state is forgotten for a few more ticks, until the hull's teleport is behind her. */
    private void settle() {
        if (settling.isEmpty()) { return; }
        var entries = settling.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) { dev.voidcraft.adapter.vs.VsEntityDragging.forget(player); }
            if (player == null || entry.getValue() <= 1) {
                entries.remove();
            } else {
                entry.setValue(entry.getValue() - 1);
            }
        }
    }

    /**
     * Saves the players and the two worlds this transfer touched (and the Overworld, which holds Valkyrien Skies'
     * ship data), flushed, once, before the ship is reactivated and its receipt written. Until that save, a crash
     * leaves the disk at its previous save on both sides, which recovery then proves and resumes. Measured, and
     * blocking: it is the same save the server's own autosave makes, limited to these levels.
     */
    /**
     * Saves the two worlds this transfer touched, destination first and source last, and the Overworld (VS's ship
     * data), flushed, with the players. Measured, and blocking.
     */
    private void scopedSave(Manifest manifest) {
        Transfer t = transfer;
        long started = System.nanoTime();
        List<DimensionKey> levels = new ArrayList<>(List.of(manifest.request().destination().frame().dimension(),
                manifest.request().source().frame().dimension()));
        if (!levels.contains(OVERWORLD)) { levels.add(OVERWORLD); }
        boolean first = true;
        for (DimensionKey dimension : levels) {
            levelOf(dimension).ifPresent(level -> level.save(null, true, false));
            if (first) { blockAt("SAVE_PARTIAL"); first = false; }
        }
        server.getPlayerList().saveAll();
        t.saved = true;
        metrics.lastSaveNanos = System.nanoTime() - started;
        blockAt("SAVED");
    }

    @Override
    public Completion reactivate(Manifest manifest, ShipHandle handle, Ownership owner, TickStamp tick) {
        Transfer t = transfer;
        Id id = manifest.request().id();
        // Normally saved in the move's own tick (moveOnce); a transfer recovered after a restart saves here.
        if (!t.saved) { scopedSave(manifest); }
        server.getPlayerList().saveAll();
        DimensionKey dimension = owner == Ownership.DESTINATION
                ? manifest.request().destination().frame().dimension()
                : manifest.request().source().frame().dimension();
        return transfers.resume(id, handle, dimension, tick);
    }

    /**
     * Quarantine: the hull stays fenced (its lifecycle record keeps it RECONCILING, so nothing simulates it), every
     * player is disconnected and every login refused, nothing is deleted, and once the QUARANTINED record is durable
     * the server stops. The pre-launch guard then refuses this world until an operator resolves it.
     */
    @Override
    public Containment contain(Manifest manifest, ShipHandle handle, TickStamp tick) {
        quarantined = true;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            PlanetPlayers.disconnect(player,
                    "Voidcraft: a planet transfer's ownership is unresolved; the world is quarantined");
        }
        note("QUARANTINE transfer " + manifest.request().id().sequence() + " ship " + manifest.fenced().ship().value()
                + ": " + lastDiagnostic);
        return new Containment(true, true, true, true);
    }

    @Override
    public void releaseResources(Id request) {
        if (transfer == null || !request.equals(transfer.id)) { return; }
        releaseTickets(transfer);
        transfers.release(request);
    }

    // ------------------------------------------------------------------------------------------------------------
    // digests
    // ------------------------------------------------------------------------------------------------------------

    private String componentDigest(ShipKey ship) {
        List<String> lines = new ArrayList<>();
        components.recordsOf(ship).forEach(record -> lines.add(record.toString()));
        lines.sort(null);
        return sha256(lines);
    }

    private String powerDigest(ShipKey ship) {
        return sha256(List.of(power.snapshotForPersist(ship).map(Object::toString).orElse("none")));
    }

    /** Every container in the hull's chunk columns within its extent: item, count and components. */
    private static int lastCargoLines;

    private static Optional<String> cargoDigest(ServerLevel level, BlockRegion extent) {
        List<String> lines = new ArrayList<>();
        for (int cx = extent.min().x() >> 4; cx <= extent.max().x() >> 4; cx++) {
            for (int cz = extent.min().z() >> 4; cz <= extent.max().z() >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) { return Optional.empty(); }
                // Positions, pending ones included: a chunk VS has just written the hull into can hold its chests as
                // pending block entities, which getBlockEntities() leaves out and nothing in empty space promotes.
                for (BlockPos pos : level.getChunk(cx, cz).getBlockEntitiesPos()) {
                    BlockEntity entity = level.getBlockEntity(pos);
                    if (entity == null) { continue; }
                    if (pos.getX() < extent.min().x() || pos.getX() > extent.max().x()
                            || pos.getY() < extent.min().y() || pos.getY() > extent.max().y()
                            || pos.getZ() < extent.min().z() || pos.getZ() > extent.max().z()
                            || !(entity instanceof Container container)) { continue; }
                    for (int slot = 0; slot < container.getContainerSize(); slot++) {
                        ItemStack stack = container.getItem(slot);
                        if (stack.isEmpty()) { continue; }
                        lines.add(pos.getX() + "," + pos.getY() + "," + pos.getZ() + "#" + slot + "="
                                + BuiltInRegistries.ITEM.getKey(stack.getItem()) + "x" + stack.getCount()
                                + (stack.hasTag() ? stack.getTag().toString() : ""));
                    }
                }
            }
        }
        lines.sort(null);
        LOGGER.debug("PLANET-CARGO {} in {}: {}", lines.size(), level.dimension().location(), lines);
        lastCargoLines = lines.size();
        return Optional.of(sha256(lines));
    }

    private static String sha256(List<String> lines) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String line : lines) {
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // developer commands
    // ------------------------------------------------------------------------------------------------------------

    /**
     * {@code /voidcraftdev planet <request>}: {@code bind-earth},
     * {@code park <ship> <face> <u> <v> <height> [vx vy vz [wx wy wz]]} (face: POS_X ... NEG_Z),
     * {@code approach <ship>}, {@code status}, {@code cancel}, {@code where <ship>}.
     *
     * @param request the words after {@code planet}
     * @return reply lines
     */
    public List<String> execute(String request) {
        TickStamp tick = now;
        String[] words = request.trim().split("\\s+");
        try {
            return switch (words[0].toLowerCase(Locale.ROOT)) {
                case "bind-earth" -> bindEarth(tick);
                case "park" -> park(words, tick);
                case "approach" -> approach(words);
                case "board" -> board(words);
                case "cancel" -> cancel();
                case "where" -> where(words, tick);
                case "status" -> status();
                default -> List.of("usage: planet bind-earth | park <ship> <face> <u> <v> <height> | approach <ship>"
                        + " | where <ship> | status | cancel");
            };
        } catch (RuntimeException refused) {
            return List.of("planet: " + refused.getMessage());
        }
    }

    private List<String> bindEarth(TickStamp tick) {
        PlanetGeometry earth = geometry.apply(EARTH, tick.tick()).orElseThrow(
                () -> new IllegalStateException("Earth is not in this world's space registry"));
        var spawn = server.overworld().getSharedSpawnPos();
        var border = server.overworld().getWorldBorder();
        PlanetBinding binding = bindings.create(PlanetBinding.atSpawn(EARTH, 1, OVERWORLD, earth.radiusMetres(),
                earth.atmosphereMetres(), spawn.getX(), spawn.getZ()),
                border.getMinX(), border.getMinZ(), border.getMaxX(), border.getMaxZ());
        return List.of("Earth bound: revision " + binding.revision() + ", half-extent " + (long) binding.radiusMetres()
                + " m, atmosphere " + (long) binding.atmosphereMetres() + " m, home (+Y) chart centre "
                + binding.chartCentre(CubeFace.values()[2]) + " in " + binding.surface());
    }

    private PlanetBinding earthBinding() {
        return bindings.bindings().stream().filter(b -> b.body().equals(EARTH)).findFirst()
                .orElseThrow(() -> new IllegalStateException("run planet bind-earth first"));
    }

    /**
     * Test fixture: puts a stopped ship in space at a chart address and height above Earth's face, in Earth's frame at
     * this tick. Earth moves 7.8 km/s through the space dimension (ADR-0126's compressed orbit), which no hull can
     * match under thrust; normal flight to that point is #41's approach controller, not this issue's.
     */
    private List<String> park(String[] words, TickStamp tick) {
        if (transfer != null) { throw new IllegalStateException("a transfer is in flight"); }
        PlanetBinding binding = earthBinding();
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        CubeFace face = CubeFace.valueOf(words[2].toUpperCase(Locale.ROOT));
        double u = Double.parseDouble(words[3]);
        double v = Double.parseDouble(words[4]);
        double height = Double.parseDouble(words[5]);
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        ShipFrame current = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship has no readable pose"));
        WorldVector linear = words.length > 8 ? new WorldVector(Double.parseDouble(words[6]),
                Double.parseDouble(words[7]), Double.parseDouble(words[8])) : new WorldVector(0, 0, 0);
        WorldVector angular = words.length > 11 ? new WorldVector(Double.parseDouble(words[9]),
                Double.parseDouble(words[10]), Double.parseDouble(words[11])) : new WorldVector(0, 0, 0);
        SurfaceMotion chart = new SurfaceMotion(new PlanetAddress(binding.body(), binding.revision(), face, u, v),
                height, current.modelAnchor(), Rotation.IDENTITY, linear, angular, VelocityPolicy.ASSISTED_PILOT);
        Motion target;
        if (current.dimension().equals(binding.surface())) {
            // On the surface leg the chart's axes are the world's: the same chart pose a capture would produce.
            target = new Motion(PlanetTransforms.surfaceFrame(binding, chart), linear, angular);
        } else {
            PlanetGeometry earth = geometry.apply(binding.body(), tick.tick()).orElseThrow();
            target = PlanetTransforms.releaseAssisted(binding, earth.frame(), chart);
        }
        if (!crewAboard(handle, current).isEmpty()) {
            // Seen live: a client standing aboard drags its own player by the hull's whole teleport and flings her a
            // million metres. Clear the hull, park it, then put the crew back with `planet board`.
            throw new IllegalStateException("crew are aboard ship " + ship.value() + "; move them off before a park");
        }
        ships.placeForFixture(handle, target);
        return List.of("parked ship " + ship.value() + " in " + target.frame().dimension() + " at " + face + " (" + u
                + ", " + v + ") " + height + " m above Earth: " + target.frame().worldAnchor());
    }

    /**
     * Test fixture: puts a player aboard a ship at a ship-local offset from her model anchor (the plate's centre), in
     * her current pose, by the same placement crew get after a transfer.
     */
    private List<String> board(String[] words) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        ServerPlayer player = server.getPlayerList().getPlayerByName(words[2]);
        if (player == null) { throw new IllegalStateException("no such player online"); }
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        ShipFrame frame = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship has no readable pose"));
        ModelPoint anchor = frame.modelAnchor();
        ModelPoint local = new ModelPoint(anchor.x() + Double.parseDouble(words[3]),
                anchor.y() + Double.parseDouble(words[4]), anchor.z() + Double.parseDouble(words[5]));
        place(player, frame, local);
        return List.of("boarded " + player.getGameProfile().getName() + " onto ship " + ship.value() + " in "
                + frame.dimension() + " at " + frame.toWorld(local));
    }

    private List<Map.Entry<ServerPlayer, ModelPoint>> crewAboard(ShipHandle handle, ShipFrame frame) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(handle).value();
        Optional<ServerLevel> level = levelOf(frame.dimension());
        if (extent.isEmpty() || level.isEmpty()) { return List.of(); }
        List<Map.Entry<ServerPlayer, ModelPoint>> aboard = new ArrayList<>();
        for (ServerPlayer player : level.orElseThrow().players()) {
            ModelPoint local = frame.toModel(new WorldPoint(player.getX(), player.getY(), player.getZ()));
            if (inside(extent.orElseThrow(), local)) { aboard.add(Map.entry(player, local)); }
        }
        return aboard;
    }

    private List<String> approach(String[] words) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        watch = new Watch(ship, earthBinding());
        ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.state().frameOf(handle).value())
                .filter(frame -> frame.dimension().equals(watch.binding.surface()))
                .ifPresent(frame -> watch.region = PlanetApproach.surfaceRegion(watch.binding, PlanetRegion.SURFACE,
                        frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y));
        return List.of("watching ship " + ship.value() + " for Earth's approach regions (" + watch.region + ")");
    }

    private List<String> cancel() {
        if (transfer == null || transfer.id == null) { return List.of("no transfer in flight"); }
        coordinator.cancel(transfer.id);
        return List.of("cancel requested for transfer " + transfer.id.sequence()
                + " (honoured only before the native move)");
    }

    private List<String> where(String[] words, TickStamp tick) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        Optional<ShipFrame> readable = ships.state().frameOf(handle).value();
        if (readable.isEmpty()) {
            return List.of("ship " + ship.value() + " epoch " + handle.epoch().value() + " state "
                    + ships.directory().stateOf(ship).value().map(Enum::name).orElse("?") + ": no readable pose");
        }
        ShipFrame frame = readable.orElseThrow();
        List<String> out = new ArrayList<>();
        out.add("ship " + ship.value() + " epoch " + handle.epoch().value() + " in " + frame.dimension() + " at "
                + frame.worldAnchor());
        ships.state().kinematicsOf(handle).value().ifPresent(k -> out.add("velocity linear="
                + k.linearVelocityMetresPerSecond() + " angular=" + k.angularVelocityRadiansPerSecond()));
        bindings.bindings().stream().filter(b -> b.body().equals(EARTH)).findFirst().ifPresent(binding -> {
            if (frame.dimension().equals(binding.surface())) {
                binding.addressAt(frame.dimension(), frame.worldAnchor()).ifPresent(address -> out.add(
                        "surface address " + address.face() + " u=" + address.u() + " v=" + address.v()
                                + " height=" + (frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y)));
            } else {
                geometry.apply(binding.body(), tick.tick()).ifPresent(earth -> {
                    WorldVector b = PlanetTransforms.bodyPoint(earth.frame(), frame.worldAnchor());
                    PlanetAddress address = PlanetTransforms.addressOf(binding, b);
                    double h = Math.max(Math.abs(b.x()), Math.max(Math.abs(b.y()), Math.abs(b.z())))
                            - binding.radiusMetres();
                    out.add("body address " + address.face() + " u=" + address.u() + " v=" + address.v()
                            + " height=" + h);
                });
            }
        });
        return out;
    }

    private List<String> status() {
        List<String> out = new ArrayList<>();
        out.add("planet journal " + (journal.usable() ? "usable" : "UNUSABLE " + journal.fault()) + ", generation "
                + journal.snapshot().generation() + ", allocated " + journal.snapshot().allocatedThrough()
                + ", receipts " + journal.snapshot().receipts().size()
                + journal.snapshot().active().map(r -> ", active #" + r.manifest().request().id().sequence() + " "
                        + r.stage()).orElse(""));
        out.add("watch " + (watch == null ? "none" : "ship " + watch.ship.value() + " region " + watch.region));
        if (transfer != null && transfer.id != null) {
            var s = coordinator.status(transfer.id);
            out.add("transfer #" + transfer.id.sequence() + " " + transfer.direction + " stage "
                    + s.stage().map(Enum::name).orElse("-") + " outcome " + s.outcome().map(Enum::name).orElse("-")
                    + " fault " + s.fault() + (s.contained() ? " CONTAINED" : "") + (s.fatalWorld() ? " FATAL" : ""));
        }
        out.add("measured: transfers " + metrics.transfers + ", admit->invoke " + metrics.lastAdmitToInvokeTicks
                + " ticks, invoke->terminal " + metrics.lastInvokeToTerminalTicks + " ticks, native move "
                + metrics.lastNativeNanos / 1_000 + " us, scoped save " + metrics.lastSaveNanos / 1_000
                + " us, most census cells in a tick " + metrics.maxCensusCellsInTick);
        out.add("pending arrivals " + arrivals.size() + (quarantined ? ", QUARANTINED" : "")
                + (lastDiagnostic.isEmpty() ? "" : ", last: " + lastDiagnostic));
        for (String event : events) { out.add("  " + event); }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // support
    // ------------------------------------------------------------------------------------------------------------

    private void countCells(int cells, TickStamp tick) {
        if (metrics.cellsTick != tick.tick()) { metrics.cellsTick = tick.tick(); metrics.cellsThisTick = 0; }
        metrics.cellsThisTick += cells;
        metrics.maxCensusCellsInTick = Math.max(metrics.maxCensusCellsInTick, metrics.cellsThisTick);
    }

    private void tellCrew(ShipKey ship, String line) {
        note("ship " + ship.value() + ": " + line);
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        if (frame.isEmpty()) { return; }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (levelKey(player.level()).equals(frame.orElseThrow().dimension())
                    && player.position().distanceTo(new net.minecraft.world.phys.Vec3(frame.orElseThrow().worldAnchor()
                    .x(), frame.orElseThrow().worldAnchor().y(), frame.orElseThrow().worldAnchor().z())) < 96) {
                PlanetPlayers.actionBar(player, line);
            }
        }
    }

    private void note(String line) {
        LOGGER.info("PLANET {}", line);
        events.add(line);
        if (events.size() > 12) { events.remove(0); }
    }

    private Optional<ServerLevel> levelOf(DimensionKey dimension) {
        return Optional.ofNullable(server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()))));
    }

    private static DimensionKey levelKey(net.minecraft.world.level.Level level) {
        ResourceLocation id = level.dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }

    private void loadArrivals() {
        Path file = directory.resolve("arrivals.properties");
        if (!Files.exists(file)) { return; }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot read " + file, failed);
        }
        for (String name : properties.stringPropertyNames()) {
            String[] parts = properties.getProperty(name).split(",");
            UUID player = UUID.fromString(name);
            String[] dimension = parts[4].split(":", 2);
            arrivals.put(player, new Arrival(player, new ShipKey(Long.parseLong(parts[0])),
                    new ModelPoint(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                            Double.parseDouble(parts[3])), new DimensionKey(dimension[0], dimension[1])));
        }
    }

    /** Written beside the journal, forced and atomically replaced, before the journal can call the crew placed. */
    private void saveArrivals() {
        Path file = directory.resolve("arrivals.properties");
        Path temporary = directory.resolve("arrivals.properties.tmp");
        StringBuilder text = new StringBuilder();
        arrivals.values().forEach(a -> text.append(a.player()).append('=').append(a.ship().value()).append(',')
                .append(a.local().x()).append(',').append(a.local().y()).append(',').append(a.local().z())
                .append(',').append(a.dimension().namespace()).append(':').append(a.dimension().path()).append('\n'));
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.ISO_8859_1)));
            channel.force(true);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot write " + file, failed);
        }
    }

    /** Stops the journal writer; an unresolved record stays on disk for the next start. */
    public void stop() {
        if (transfer != null) { releaseTickets(transfer); }
        journal.close();
    }
}
