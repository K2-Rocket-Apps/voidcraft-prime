package dev.voidcraft.bootstrap.farhull;

import dev.voidcraft.adapter.fabric.farhull.FabricFarHullTints;
import dev.voidcraft.adapter.fabric.farhull.FarHullNetworking;
import dev.voidcraft.bootstrap.engine.DistantShips;
import dev.voidcraft.bootstrap.engine.DistantShips.DormantHull;
import dev.voidcraft.bootstrap.engine.ShipEngines;
import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.contract.farhull.HelloGate;
import dev.voidcraft.domain.farhull.FarHullBreachStream;
import dev.voidcraft.domain.farhull.FarHullDormantPick;
import dev.voidcraft.domain.farhull.FarHullInterest;
import dev.voidcraft.domain.farhull.FarHullPalette;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.domain.farhull.FarHullStream;
import dev.voidcraft.domain.farhull.HullBlockShells;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.WarpCorridor;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #999's server side: tells each opted-in player where the hulls they could see from far away are, and sends
 * each hull's outer surface once, on request, in bounded pieces.
 *
 * <p><b>What is disclosed.</b> Plain sight, not sensors (ADR-0031 decides what a crew knows; this decides only what
 * an eye could see): a hull in the player's dimension, beyond half the engine's own load distance, inside her
 * size-scaled visual range, and not hidden by her stealth field; a dormant hull that was stealthed when her shape was
 * last made is hidden from everyone. A hull is never sent before her shape exists, so a pose is never disclosed
 * without the surface it belongs to, and the surface is the outside only ({@code FarHullMesher}). A hull nobody can
 * see costs nothing: her shape is made only while somebody could see her.
 *
 * <p><b>What is never done.</b> No chunk is loaded, ticketed or kept: sections are read only when resident, a dormant
 * hull is read from the transform the engine keeps in memory and from her saved shape, and both are fenced by
 * incarnation. Nothing a client sends is trusted: a request must name a hull that player is being sent now, with her
 * current incarnation and revision, and is otherwise dropped and counted.
 *
 * <p><b>Budgets.</b> Planning every second tick; motion intervals by distance; at most 16 queued levels a player;
 * {@link FarHullConfig#playerBytesPerTick} and {@link FarHullConfig#totalBytesPerTick} of shape a tick; scanning within
 * {@link FarHullShapes#SECTIONS_PER_TICK}; meshing and file work on two daemon threads with bounded queues.
 *
 * <p><b>Break-ins.</b> The corridor is blind but for one exception (ADR-0187): the crews of a break-in are sent the
 * ships it shows them ({@code FarHullSight.shownInBreach}), on their own channel and stream
 * ({@link FarHullBreachStream}), at no place, every level pushed unasked, coarsest first, inside the same byte
 * budgets. Stealth withholds them as it withholds every far hull.
 */
public final class FarHullRuntime implements FarHullNetworking.Handler {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/far-hull");
    /** Somebody who is aboard no ship: a stealthed hull is hidden from them. */
    private static final UUID NOBODY = new UUID(0, 0);
    private static final int MAX_QUEUED_LEVELS = 16;
    private static final int ENCODED_CACHE = 64;
    private static final int RETIRED_TICKS = 200;
    private static final int MAX_DORMANT_SHAPES = 64;
    /** New dormant shapes read a refresh, at most: a viewer arriving among many hulls queues them over seconds. */
    private static final int DORMANT_READS_PER_REFRESH = 8;
    private static final String SPACE = "voidcraft:space";
    private static final int DORMANT_REFRESH_TICKS = 20;
    private static final int MISSING_RETRY_TICKS = 600;
    /** How often every active hull's stealth is read, viewers or none, so her saved shape says it. */
    private static final int STEALTH_TICKS = 20;

    private final MinecraftServer server;
    private final DistantShips ships;
    private final BiPredicate<ShipKey, UUID> hidden;
    private final Predicate<ShipKey> awayInWarp;
    /** ADR-0187: the ships each player is shown by an open break-in, by engine id. */
    private final Supplier<FarHullSight.BreachView> breaches;
    /** The break-in streams of the players shown one, kept until each has been told it is over. */
    private final FarHullBreaches breachLanes;
    private final FarHullConfig config;
    private final FarHullInterest.Config interest;
    private final FarHullShapes shapes;
    /** ADR-0182 Amendment 2: the outside blocks of a break-in's hulls, read as they are demanded. */
    private final HullBlockShells<List<byte[]>> blockShells;
    private final FarHullFileStore store;
    private final ThreadPoolExecutor mesher = worker("voidcraft-far-hull-mesh", 4);
    private final ThreadPoolExecutor io = worker("voidcraft-far-hull-io", 32);
    private final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
    private final Map<Long, Track> tracks = new HashMap<>();
    /** Saved shapes of the dormant hulls {@link FarHullDormantPick} chose, at most {@link #MAX_DORMANT_SHAPES}. */
    private final Map<Long, FarHullShapes.Shape> dormantShapes = new HashMap<>();
    /** The dormant hulls whose shapes are held or being read: chosen each refresh, and kept while in reach. */
    private Set<Long> dormantWanted = Set.of();
    private final Set<Long> dormantReading = new HashSet<>();
    private final Map<Long, Long> dormantMissing = new HashMap<>();
    /** Active stealthed hulls whose file has been told so (restamped, or deleted when no shape was held). */
    private final FarHullSight.Keeper stealthKept = new FarHullSight.Keeper();
    /** Each player's hello gate, kept across their hellos so one cannot restart their stream every tick. */
    private final Map<UUID, HelloGate> gates = new HashMap<>();
    private final ConcurrentLinkedQueue<Loaded> loaded = new ConcurrentLinkedQueue<>();
    private final Map<Long, Long> retired = new HashMap<>();
    private final Map<Long, Served> served = new HashMap<>();
    private final Map<String, byte[]> encoded = new LinkedHashMap<>(16, 0.75f, true);
    private List<DormantHull> dormant = List.of();
    private long dormantAt = Long.MIN_VALUE / 2;
    private long motionBytes;
    private long shapeBytes;
    private long blockBytes;
    private long refused;
    private long peakTickBytes;
    private int rotation;

    private static final class Viewer extends FarHullLane {
        final UUID player;
        int range;
        final FarHullStream stream = new FarHullStream();

        Viewer(UUID player, int range) {
            this.player = player;
            this.range = range;
        }
    }

    private record Track(WorldPoint at, long tick) { }

    private record Loaded(long engineId, Optional<FarHullShapes.Shape> shape) { }

    /** What a hull was last planned with: her current shape and how many players were sent her. */
    private record Served(long id, ShipKey key, int incarnation, FarHullShapes.Shape shape, boolean active,
            int players) { }

    private record Candidate(long id, ShipKey key, ShipEpoch epoch, WorldPoint worldAnchor, ModelPoint modelAnchor,
            Rotation rotation, WorldVector velocity, WorldVector angular, double radius, boolean jumped,
            FarHullShapes.Shape shape, boolean active, boolean stealthed, boolean away) { }

    /**
     * @param server the server
     * @param ships the ship adapter
     * @param hidden whether a ship is hidden from a player (stealthed and they are not aboard, ADR-0148 D5)
     * @param awayInWarp whether a ship is away in warp ({@link FarHullSight#awayInWarp}), so drawn by nobody
     * @param breaches the ships each player is shown by an open break-in (ADR-0187), by engine id, with the ticks to
     *     each one's tear
     * @param config the operator's settings
     */
    public FarHullRuntime(MinecraftServer server, DistantShips ships, BiPredicate<ShipKey, UUID> hidden,
            Predicate<ShipKey> awayInWarp, Supplier<FarHullSight.BreachView> breaches, FarHullConfig config) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.hidden = Objects.requireNonNull(hidden, "hidden");
        this.awayInWarp = Objects.requireNonNull(awayInWarp, "awayInWarp");
        this.breaches = Objects.requireNonNull(breaches, "breaches");
        this.config = Objects.requireNonNull(config, "config");
        double load;
        try {
            load = ShipEngines.selected().loadDistances().loadMetres();
        } catch (RuntimeException | LinkageError unavailable) {
            load = 128;
        }
        this.interest = config.interest(load);
        FarHullPalette tints = type -> FabricFarHullTints.tint(type.namespace(), type.path());
        this.shapes = new FarHullShapes(ships.directory(), ships.blocks(), tints, mesher);
        this.blockShells = new HullBlockShells<>(ships.directory(), ships.blocks(),
                type -> FabricFarHullTints.seeThrough(type.namespace(), type.path()), mesher,
                FarHullBlocksWire::bodies);
        this.breachLanes = new FarHullBreaches(shapes, blockShells, hidden);
        this.store = new FarHullFileStore(server.getWorldPath(LevelResource.ROOT).resolve("voidcraft")
                .resolve("far-hulls"));
        ships.blocks().addStructureListener(shapes);
        ships.blocks().addStructureListener(blockShells);
        blockShells.onOutcome(FarHullRuntime::told);
        shapes.onFinished(this::save);
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                ShipKey key = transition.after().ship();
                // A ship retired because she sat unloaded past the retention window still exists in the engine and
                // is still drawn from her saved shape; only a ship the engine deleted loses it.
                boolean deleted = transition.reason() == LifecycleReason.DELETED_THROUGH_ENGINE;
                if (!deleted) {
                    return; // she is still dormant in the engine: keep her shape, in memory and on disk
                }
                blockShells.forget(key);
                ships.engineIdFor(key).ifPresent(id -> {
                    dormantShapes.remove(id);
                    retired.put(id, server.getTickCount() + 0L);
                    long engineId = id;
                    try {
                        io.execute(() -> store.delete(engineId));
                    } catch (RuntimeException busy) {
                        LOGGER.debug("far hull file of {} left for later", engineId);
                    }
                });
                shapes.forget(key);
            }
        });
        for (String problem : config.problems()) {
            LOGGER.warn("far hulls: {}", problem);
        }
        LOGGER.info("far hulls {}: range up to {} m, {} m a metre of radius, inside {} m left to the engine",
                config.enabled() ? "on" : "off", (long) interest.cap(), (long) interest.sizeFactor(),
                (long) interest.innerRadius());
    }

    private static ThreadPoolExecutor worker(String name, int queue) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queue), runnable -> {
                    Thread thread = new Thread(runnable, name);
                    thread.setDaemon(true);
                    thread.setPriority(Thread.NORM_PRIORITY - 1);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    // ------------------------------------------------------------------ client messages

    @Override
    public void hello(ServerPlayer player, int maxRangeMetres) {
        if (!config.enabled() || maxRangeMetres <= 0) {
            viewers.remove(player.getUUID());
            gates.remove(player.getUUID()); // a held hello must not bring back a stream the client turned off
            return;
        }
        // A hello starts the player's stream afresh: the client sends one when it joins, changes dimension, respawns or
        // changes its setting, each of which empties its store, so everything in range is sent again at once. One
        // within a second of the last is held, and the last one held is answered when the second is up.
        if (gates.computeIfAbsent(player.getUUID(), ignored -> new HelloGate()).offer(maxRangeMetres,
                server.getTickCount())) {
            start(player.getUUID(), maxRangeMetres);
        }
    }

    private void start(UUID player, int maxRangeMetres) {
        viewers.put(player, new Viewer(player, (int) Math.min(maxRangeMetres, interest.cap())));
    }

    @Override
    public void request(ServerPlayer player, List<FarHullWire.Request> requests) {
        Viewer viewer = viewers.get(player.getUUID());
        if (viewer == null) {
            refused += requests.size();
            return;
        }
        Set<Long> sent = viewer.stream.sentIds();
        for (FarHullWire.Request request : requests) {
            Served hull = served.get(request.id());
            if (viewer.queue.size() >= MAX_QUEUED_LEVELS || hull == null || !sent.contains(request.id())
                    || hull.incarnation() != request.incarnation()
                    || hull.shape().revision() != request.revision()) {
                refused++;
                continue;
            }
            FarHullLevel level = hull.shape().level(request.level());
            String key = request.id() + "/" + request.incarnation() + "/" + request.revision() + "/" + level.level();
            if (viewer.levels.contains(key) || !viewer.stream.answer(request.id(), request.incarnation(),
                    request.revision(), request.level(), level.level())) {
                continue; // queued already, or a substitute for a level she lacks that this player already has
            }
            viewer.levels.add(key);
            viewer.queue.add(new FarHullLane.Outgoing(key, request.id(), level.level(), FarHullWire.encodePieces(
                    request.id(), request.incarnation(), request.revision(), level.level(),
                    encodedLevel(key, level))));
        }
    }

    @Override
    public void left(ServerPlayer player) {
        viewers.remove(player.getUUID());
        gates.remove(player.getUUID());
        breachLanes.left(player.getUUID());
    }

    // ------------------------------------------------------------------ the tick

    /** One server tick. */
    public void tick() {
        long tick = server.getTickCount();
        for (Loaded result; (result = loaded.poll()) != null; ) {
            dormantReading.remove(result.engineId());
            if (result.shape().isPresent()) {
                if (dormantWanted.contains(result.engineId())) {
                    dormantShapes.put(result.engineId(), result.shape().orElseThrow());
                }
            } else {
                dormantMissing.put(result.engineId(), tick);
            }
        }
        shapes.tick(tick);
        blockShells.tick(tick);
        retired.values().removeIf(at -> tick - at > RETIRED_TICKS);
        if (tick % STEALTH_TICKS == 0) {
            keepStealth();
            dormantMissing.values().removeIf(at -> tick - at >= MISSING_RETRY_TICKS);
        }
        if (!config.enabled()) {
            return;
        }
        FarHullSight.BreachView view = tick % 2 == 0 ? breaches.get() : FarHullSight.BreachView.NONE;
        if (viewers.isEmpty() && breachLanes.size() == 0 && view.shown().isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, HelloGate> gate : gates.entrySet()) {
            gate.getValue().due(tick).ifPresent(range -> start(gate.getKey(), range));
        }
        if (tick % 2 == 0) {
            plan(tick, view);
        }
        sendPieces(tick);
    }

    private void plan(long tick, FarHullSight.BreachView shownInBreach) {
        Map<String, List<WorldPoint>> eyes = new HashMap<>();
        for (Viewer viewer : viewers.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player != null) {
                eyes.computeIfAbsent(player.serverLevel().dimension().location().toString(),
                        ignored -> new ArrayList<>()).add(new WorldPoint(player.getX(), player.getY(), player.getZ()));
            }
        }
        if (tick - dormantAt >= DORMANT_REFRESH_TICKS) {
            dormant = ships.dormantHulls();
            dormantAt = tick;
            pickDormant(eyes);
        }
        Map<String, List<Candidate>> byDimension = new HashMap<>();
        Set<Long> active = new HashSet<>();
        for (ShipHandle handle : ships.directory().activeShips()) {
            Candidate candidate = activeCandidate(handle, tick);
            if (candidate != null) {
                active.add(candidate.id());
                byDimension.computeIfAbsent(dimensionOf(handle), ignored -> new ArrayList<>()).add(candidate);
            }
        }
        for (DormantHull hull : dormant) {
            if (!active.contains(hull.engineId())) {
                Candidate candidate = dormantCandidate(hull, tick);
                if (candidate != null) {
                    byDimension.computeIfAbsent(hull.dimension().toString(), ignored -> new ArrayList<>())
                            .add(candidate);
                }
            }
        }
        Map<Long, Integer> players = new HashMap<>();
        Map<Long, Candidate> planned = new HashMap<>();
        for (Viewer viewer : List.copyOf(viewers.values())) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player == null) {
                viewers.remove(viewer.player);
                gates.remove(viewer.player);
                continue;
            }
            String dimension = player.level().dimension().location().toString();
            List<Candidate> here = byDimension.getOrDefault(dimension, List.of());
            WorldPoint eye = new WorldPoint(player.getX(), player.getEyeY(), player.getZ());
            boolean inCorridor = inCorridor(dimension, eye);
            List<FarHullStream.Sighting> sightings = new ArrayList<>(here.size());
            for (Candidate candidate : here) {
                boolean hiddenHere = FarHullSight.hidden(new FarHullSight.Hull(candidate.active(),
                        candidate.active() && hidden.test(candidate.key(), viewer.player), candidate.stealthed(),
                        candidate.away()), inCorridor);
                double distance = candidate.worldAnchor().distanceTo(eye);
                if (candidate.active() && !hiddenHere && distance > interest.innerRadius()
                        && distance <= FarHullInterest.range(interest, candidate.radius(), viewer.range)) {
                    shapes.demand(candidate.key(), candidate.epoch(), candidate.stealthed(), tick);
                }
                if (candidate.shape() == null) {
                    continue;
                }
                planned.put(candidate.id(), candidate);
                sightings.add(new FarHullStream.Sighting(candidate.id(), (int) candidate.epoch().value(),
                        candidate.shape().revision(), candidate.worldAnchor(), candidate.modelAnchor(),
                        candidate.rotation(), candidate.velocity(), candidate.angular(), candidate.radius(),
                        candidate.jumped(), hiddenHere));
            }
            List<FarHullEntry> entries = viewer.stream.plan(tick, eye, viewer.range, interest, sightings,
                    retired.keySet());
            for (int from = 0; from < entries.size(); from += FarHullWire.MAX_ENTRIES) {
                byte[] bytes = FarHullWire.encodeMotion(tick, entries.subList(from,
                        Math.min(entries.size(), from + FarHullWire.MAX_ENTRIES)));
                if (FarHullNetworking.sendMotion(player, bytes)) {
                    motionBytes += bytes.length;
                }
            }
            for (long id : viewer.stream.sentIds()) {
                players.merge(id, 1, Integer::sum);
            }
        }
        planBreaches(tick, shownInBreach, byDimension);
        served.clear();
        for (Candidate candidate : planned.values()) {
            served.put(candidate.id(), new Served(candidate.id(), candidate.key(), (int) candidate.epoch().value(),
                    candidate.shape(), candidate.active(), players.getOrDefault(candidate.id(), 0)));
        }
        tracks.keySet().removeIf(id -> !planned.containsKey(id) && !active.contains(id));
    }

    /** ADR-0187: each player a break-in shows ships to is sent them from the corridor ({@link FarHullBreaches}). */
    private void planBreaches(long tick, FarHullSight.BreachView shownInBreach,
            Map<String, List<Candidate>> byDimension) {
        if (shownInBreach.shown().isEmpty() && breachLanes.size() == 0) {
            return;
        }
        Map<Long, FarHullBreaches.Hull> hulls = new HashMap<>();
        for (List<Candidate> each : byDimension.values()) {
            for (Candidate c : each) {
                hulls.putIfAbsent(c.id(), new FarHullBreaches.Hull(c.id(), c.key(), c.epoch(), c.radius(), c.active(),
                        c.stealthed(), c.away(), c.shape()));
            }
        }
        motionBytes += breachLanes.plan(tick, shownInBreach, hulls, new FarHullBreaches.Crew() {
            @Override
            public boolean online(UUID player) {
                return server.getPlayerList().getPlayer(player) != null;
            }

            @Override
            public boolean inCorridor(UUID player) {
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                return online != null && FarHullRuntime.inCorridor(online.level().dimension().location().toString(),
                        new WorldPoint(online.getX(), online.getEyeY(), online.getZ()));
            }

            @Override
            public boolean send(UUID player, byte[] motion) {
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                return online != null && FarHullNetworking.sendBreach(online, motion);
            }

            @Override
            public String name(UUID player) {
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                return online == null ? player.toString() : online.getGameProfile().getName();
            }
        }, this::encodedLevel);
    }

    private byte[] encodedLevel(String key, FarHullLevel level) {
        byte[] body = encoded.computeIfAbsent(key, ignored -> FarHullWire.encodeLevel(level));
        while (encoded.size() > ENCODED_CACHE) {
            encoded.remove(encoded.keySet().iterator().next());
        }
        return body;
    }

    /**
     * Reads every active hull's stealth, whether or not anybody is looking, and makes her saved shape say it: a held
     * shape is restamped (and saved by {@link #save}), and a stealthed hull with no shape held has her old file
     * deleted, so a hull that cloaks and then goes dormant is never served from a shape saved in plain sight
     * (ADR-0182 decision 2). A file write the queue refused is tried again the next time.
     */
    private void keepStealth() {
        Set<Long> activeIds = new HashSet<>();
        for (ShipHandle handle : ships.directory().activeShips()) {
            ShipKey key = handle.ship();
            Optional<Long> id = ships.engineIdFor(key);
            if (id.isEmpty()) {
                continue;
            }
            long engineId = id.orElseThrow();
            activeIds.add(engineId);
            boolean stealthed = hidden.test(key, NOBODY);
            Optional<FarHullShapes.Shape> held = shapes.stealth(key, stealthed);
            if (stealthed) {
                dormantShapes.remove(engineId);
            }
            Runnable keep = switch (stealthKept.decide(engineId, stealthed, held.isPresent())) {
                case NOTHING -> null;
                case WRITE_SHAPE -> () -> {
                    try {
                        store.write(engineId, held.orElseThrow());
                    } catch (java.io.IOException failure) {
                        store.delete(engineId);
                    }
                };
                case DELETE_FILE -> () -> store.delete(engineId);
            };
            if (keep == null) {
                continue;
            }
            try {
                io.execute(keep);
                stealthKept.submitted(engineId);
            } catch (RuntimeException busy) {
                LOGGER.debug("far hull file of stealthed {} left for the next pass", engineId);
            }
        }
        stealthKept.retainOnly(activeIds);
    }

    private Candidate activeCandidate(ShipHandle handle, long tick) {
        ShipKey key = handle.ship();
        Optional<Long> id = ships.engineIdFor(key);
        var kinematics = ships.state().kinematicsOf(handle);
        var extent = ships.blocks().extentOf(handle);
        if (id.isEmpty() || !kinematics.isAvailable() || !extent.isAvailable()) {
            return null;
        }
        var motion = kinematics.orElseThrow();
        var frame = motion.frame();
        boolean jumped = jumped(id.orElseThrow(), frame.worldAnchor(),
                motion.linearVelocityMetresPerSecond().length(), tick);
        FarHullShapes.Shape shape = FarHullBreaches.heldShape(shapes, key, handle.epoch());
        boolean away = awayInWarp.test(key) || inCorridor(frame.dimension().toString(), frame.worldAnchor());
        return new Candidate(id.orElseThrow(), key, handle.epoch(), frame.worldAnchor(), frame.modelAnchor(),
                frame.rotation(), motion.linearVelocityMetresPerSecond(), motion.angularVelocityRadiansPerSecond(),
                radius(frame.modelAnchor(), extent.orElseThrow()), jumped, shape, true,
                hidden.test(key, NOBODY), away);
    }

    /** A dormant ship can retain its identity without a live handle. Never pair its pose with a recycled mesh. */
    static boolean matchesStoredShip(Optional<ShipKey> identity, ShipKey cached) {
        return identity.isEmpty() || identity.orElseThrow().equals(cached);
    }

    private Candidate dormantCandidate(DormantHull hull, long tick) {
        // A ship's epoch moves on with every lifecycle transition, so going dormant changes it: her shape is hers by
        // her key, not by the epoch it was scanned in.
        FarHullShapes.Shape shape = null;
        var identity = hull.handle().map(ShipHandle::ship).or(() -> ships.shipKeyForEngine(hull.engineId()));
        if (hull.handle().isPresent()) {
            shape = shapes.shape(hull.handle().orElseThrow().ship()).orElse(null);
        }
        if (shape == null) {
            shape = dormantShapes.get(hull.engineId());
            if (shape != null && !matchesStoredShip(identity, shape.ship())) {
                shape = null;
            }
            if (shape == null && dormantWanted.contains(hull.engineId())) {
                readLater(hull.engineId(), tick);
            }
        }
        boolean stealthed = shape != null && shape.stealthed();
        if (identity.isPresent()) {
            stealthed |= hidden.test(identity.orElseThrow(), NOBODY);
        }
        ShipKey key = shape != null ? shape.ship() : hull.handle().map(ShipHandle::ship).orElse(null);
        ShipEpoch epoch = shape != null ? shape.epoch() : hull.handle().map(ShipHandle::epoch).orElse(null);
        if (key == null || epoch == null) {
            return null;
        }
        boolean jumped = jumped(hull.engineId(), hull.worldAnchor(), 0, tick);
        boolean away = awayInWarp.test(key) || inCorridor(hull.dimension().toString(), hull.worldAnchor());
        return new Candidate(hull.engineId(), key, epoch, hull.worldAnchor(), hull.modelAnchor(), hull.rotation(),
                WorldVector.ZERO, WorldVector.ZERO, radius(hull.modelAnchor(), hull.extent()), jumped, shape, false,
                stealthed, away);
    }

    /**
     * Chooses which dormant hulls near a viewer have their saved shape held ({@link FarHullDormantPick}): the ones
     * that look largest from the nearest viewer, kept while in reach, at most {@value #MAX_DORMANT_SHAPES}. Every
     * other held shape is let go, and a hull known to have no file is left out until it is tried again.
     */
    private void pickDormant(Map<String, List<WorldPoint>> eyes) {
        List<FarHullDormantPick.Near> near = new ArrayList<>();
        for (DormantHull hull : dormant) {
            if (dormantMissing.containsKey(hull.engineId())) {
                continue;
            }
            double radius = radius(hull.modelAnchor(), hull.extent());
            double reach = interest.cap() + radius;
            double nearest = Double.MAX_VALUE;
            for (WorldPoint eye : eyes.getOrDefault(hull.dimension().toString(), List.of())) {
                nearest = Math.min(nearest, eye.distanceTo(hull.worldAnchor()));
            }
            if (nearest <= reach) {
                near.add(new FarHullDormantPick.Near(hull.engineId(), nearest, radius));
            }
        }
        Set<Long> held = new HashSet<>(dormantShapes.keySet());
        held.addAll(dormantReading);
        dormantWanted = FarHullDormantPick.pick(near, held, MAX_DORMANT_SHAPES, DORMANT_READS_PER_REFRESH);
        dormantShapes.keySet().retainAll(dormantWanted);
    }

    private static boolean inCorridor(String dimension, WorldPoint at) {
        return SPACE.equals(dimension) && WarpCorridor.inSector(at.x(), at.z());
    }

    private void readLater(long engineId, long tick) {
        Long missing = dormantMissing.get(engineId);
        if (dormantReading.contains(engineId) || (missing != null && tick - missing < MISSING_RETRY_TICKS)) {
            return;
        }
        dormantReading.add(engineId);
        try {
            io.execute(() -> loaded.add(new Loaded(engineId, store.read(engineId))));
        } catch (RuntimeException busy) {
            dormantReading.remove(engineId);
        }
    }

    private boolean jumped(long id, WorldPoint at, double speed, long tick) {
        Track last = tracks.put(id, new Track(at, tick));
        if (last == null || tick <= last.tick()) {
            return false;
        }
        return FarHullInterest.isJump(at.distanceTo(last.at()) / (tick - last.tick()), speed);
    }

    private static double radius(ModelPoint anchor, BlockRegion extent) {
        double dx = Math.max(Math.abs(extent.min().x() - anchor.x()), Math.abs(extent.max().x() + 1 - anchor.x()));
        double dy = Math.max(Math.abs(extent.min().y() - anchor.y()), Math.abs(extent.max().y() + 1 - anchor.y()));
        double dz = Math.max(Math.abs(extent.min().z() - anchor.z()), Math.abs(extent.max().z() + 1 - anchor.z()));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private String dimensionOf(ShipHandle handle) {
        var frame = ships.state().frameOf(handle);
        return frame.isAvailable() ? frame.orElseThrow().dimension().toString() : "";
    }

    private void sendPieces(long tick) {
        int total = config.totalBytesPerTick();
        int spent = 0;
        Set<UUID> players = new java.util.LinkedHashSet<>(viewers.keySet());
        players.addAll(breachLanes.players());
        List<UUID> order = List.copyOf(players);
        int first = order.isEmpty() ? 0 : Math.floorMod(rotation++, order.size());
        for (int i = 0; i < order.size(); i++) {
            UUID id = order.get((first + i) % order.size());
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                continue;
            }
            Viewer viewer = viewers.get(id);
            FarHullBreaches.Lane breach = breachLanes.lane(id);
            // One credit a player, their viewer's when they have one: a break-in's hulls go inside the same budget.
            FarHullLane credit = viewer != null ? viewer : breach;
            boolean empty = (viewer == null || viewer.queue.isEmpty()) && (breach == null || breach.queue.isEmpty());
            if (empty) {
                credit.credit = 0;
                continue;
            }
            // Credit, not a hard per-tick cap: a 16 KB piece goes out every other tick at an 8 KB budget, so the
            // average holds and a piece larger than one tick's budget still goes. Viewers take turns going first.
            int budget = config.playerBytesPerTick();
            credit.credit = Math.min(credit.credit + budget, budget + FarHullWire.SHAPE_BYTES);
            // A break-in's hulls first: they are about to be seen near by.
            for (FarHullLane lane : breach == null ? List.<FarHullLane>of(viewer) : viewer == null
                    ? List.<FarHullLane>of(breach) : List.<FarHullLane>of(breach, viewer)) {
                int sent = drain(player, lane, credit, spent, total, tick);
                if (sent < 0) {
                    if (lane == breach) {
                        breach.stream.resend(); // what was queued is lost: pushed again next plan
                    }
                    continue;
                }
                spent += sent;
            }
        }
        peakTickBytes = Math.max(peakTickBytes, spent);
    }

    /** @return the bytes sent from one queue, or -1 when the client stopped listening and the queue was emptied */
    private int drain(ServerPlayer player, FarHullLane lane, FarHullLane credit, int spentBefore, int total,
            long tick) {
        return FarHullLane.drain(lane, credit, spentBefore, total, tick, (piece, bytes) -> {
            if (piece.blocks) {
                if (!FarHullNetworking.sendBlocks(player, bytes)) {
                    return false;
                }
                blockBytes += bytes.length;
                return true;
            }
            if (!FarHullNetworking.sendShape(player, bytes)) {
                return false;
            }
            shapeBytes += bytes.length;
            return true;
        });
    }

    /** What a read of a hull's blocks came to, in the log: built, or too large and why (ADR-0182 Amendment 2). */
    private static void told(HullBlockShells.Outcome<List<byte[]>> outcome) {
        if (outcome.ready() != null) {
            HullBlockShells.Ready<List<byte[]>> ready = outcome.ready();
            LOGGER.info("FAR-HULL-BLOCKS built ship={} incarnation={} revision={} blocks={} sections={} bytes={}"
                    + " readTicks={}", ready.ship(), ready.epoch().value(), ready.revision(), ready.blocks(),
                    ready.sections(), ready.encoded().stream().mapToInt(body -> body.length).sum(),
                    ready.readTicks());
        } else {
            LOGGER.info("FAR-HULL-BLOCKS too large ship={} incarnation={}: {}; she is drawn as her far hull",
                    outcome.ship(), outcome.epoch().value(), outcome.tooLarge());
        }
    }

    private void save(FarHullShapes.Shape shape) {
        Optional<Long> id = ships.engineIdFor(shape.ship());
        if (id.isEmpty()) {
            return;
        }
        long engineId = id.orElseThrow();
        try {
            io.execute(() -> {
                try {
                    store.write(engineId, shape);
                } catch (java.io.IOException failure) {
                    LOGGER.debug("far hull of {} not saved: {}", engineId, failure.getMessage());
                }
            });
        } catch (RuntimeException busy) {
            LOGGER.debug("far hull of {} not saved: the file queue is full", engineId);
        }
    }

    // ------------------------------------------------------------------ diagnostics

    /** @return {@code /voidcraftdev farhull}'s lines */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(java.util.Locale.ROOT,
                "far hulls #999: %s range<=%dm factor=%d inner=%dm viewers=%d motionBytes=%d shapeBytes=%d"
                        + " peakTickBytes=%d refused=%d dormant=%d breach=%d",
                config.enabled() ? "on" : "off", (long) interest.cap(), (long) interest.sizeFactor(),
                (long) interest.innerRadius(), viewers.size(), motionBytes, shapeBytes, peakTickBytes, refused,
                dormant.size(), breachLanes.size()));
        lines.add("  shapes: " + shapes.describe());
        lines.add("  blocks (ADR-0182 Amendment 2): " + blockShells.describe() + " blockBytes=" + blockBytes);
        for (Viewer viewer : viewers.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            lines.add("  viewer " + (player == null ? viewer.player : player.getGameProfile().getName()) + " range="
                    + viewer.range + "m " + viewer.stream.describe() + " queuedLevels=" + viewer.queue.size());
        }
        for (Map.Entry<UUID, String> lane : breachLanes.describe().entrySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(lane.getKey());
            lines.add("  break-in " + (player == null ? lane.getKey() : player.getGameProfile().getName()) + " "
                    + lane.getValue());
        }
        List<Served> hulls = new ArrayList<>(served.values());
        hulls.sort(java.util.Comparator.comparingLong(Served::id));
        for (Served hull : hulls) {
            StringBuilder levels = new StringBuilder();
            for (FarHullLevel level : hull.shape().levels()) {
                levels.append(" L").append(level.level()).append('=').append(level.quadCount()).append("q/")
                        .append(level.quadCount() * FarHullWire.QUAD_BYTES).append('B');
            }
            lines.add("  ship#" + hull.key().value() + " id=" + hull.id() + " " + (hull.active() ? "active" : "dormant")
                    + " rev=" + hull.shape().revision() + levels + " players=" + hull.players()
                    + (hull.shape().stealthed() ? " stealthed" : ""));
        }
        return lines;
    }

    /** Stops the worker threads; the server is stopping. */
    public void shutdown() {
        mesher.shutdownNow();
        io.shutdown();
        viewers.clear();
        breachLanes.clear();
    }

    /** @return where the shapes are kept, for the boot log */
    public Path directory() {
        return store.fileOf(0).getParent();
    }
}
