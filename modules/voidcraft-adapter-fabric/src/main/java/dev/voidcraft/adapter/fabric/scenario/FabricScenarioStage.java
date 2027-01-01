package dev.voidcraft.adapter.fabric.scenario;

import dev.voidcraft.application.scenario.ScenarioShipFactory;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiFunction;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Minecraft half of a developer scenario's stage: surveying, force-loading, laying pads, moving
 * the observer and talking to them.
 *
 * <p>Every mutation records exactly what it changed and its undo changes only that: a force-load
 * releases only chunks it forced itself, so a chunk the operator had already force-loaded stays
 * forced; a pad is laid only over air and removed only where its block still stands. The physics
 * engine's part — creating, naming and deleting ships — is the {@link ScenarioShipFactory} the
 * composition root hands in, so this class names no Valkyrien Skies type.
 *
 * <p>Server thread only.
 */
public final class FabricScenarioStage implements ScenarioStage {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-scenario");

    /** The most cells one pad may cover. */
    static final long MAX_PAD_CELLS = 16_384L;

    /** The most chunks one force-load may touch. */
    static final int MAX_FORCED_CHUNKS = 512;

    /**
     * The most chunks this stage keeps forced at once, across every call: a capital hull's shipyard
     * and its arena are force-loaded in {@link #MAX_FORCED_CHUNKS}-chunk slices, and this bounds the
     * sum so no scenario can pin an unbounded part of the world in memory.
     */
    static final int MAX_TOTAL_FORCED_CHUNKS = 6_144;

    /** Lapses by itself, so an arena given up half way leaves nothing behind. */
    private static final TicketType<ChunkPos> APPROACH_TICKET = TicketType.create("voidcraft_arena_approach",
            Comparator.comparingLong(ChunkPos::toLong), ChunkApproach.TICKET_TICKS);

    private final ChunkApproach<ServerLevel> approach = new ChunkApproach<>((level, centre, radius) ->
            level.getChunkSource().addRegionTicket(APPROACH_TICKET, centre, radius, centre));

    private int totalForced;

    /**
     * The most of one server tick {@link #finishLoading} gives the chunk system, shared by every caller in that tick
     * (Fault 3 of the 2026-12-28 far-ship gallery). Minecraft runs a chunk's main-thread steps between ticks only while
     * {@code MinecraftServer.haveTime()}; behind its schedule it stops at the first empty poll, and its chunk sorter
     * delivers those steps one chunk at a time, so a lagging server made about 9 chunks a second whole. Measured live,
     * this share ran 1,000 to 2,000 tasks a second and loaded a 240-chunk arena in 1.3 s that had taken 45 s without
     * it. Four milliseconds is a twelfth of a tick.
     */
    static final long CHUNK_WORK_NANOS_PER_TICK = 4_000_000L;

    private final ChunkWorkBudget chunkWork = new ChunkWorkBudget(CHUNK_WORK_NANOS_PER_TICK, System::nanoTime,
            ChunkWorkBudget::spin);

    /**
     * The stage of the most recent server, for the connection hooks. It is replaced when the next
     * server composes its own, never cleared; each hook checks it belongs to the server it fires on.
     */
    private static volatile FabricScenarioStage current;

    private static boolean hooksRegistered;

    private final MinecraftServer server;
    private final ScenarioShipFactory ships;
    private BuildTuning buildTuning;

    public void configureBuild(BuildTuning tuning) {
        buildTuning = Objects.requireNonNull(tuning, "tuning");
    }

    @Override
    public Optional<BuildTuning> buildTuning() {
        return Optional.ofNullable(buildTuning);
    }

    /** Observers being moved, by player: what to put back. */
    private final Map<UUID, ObserverSnapshot> observing = new HashMap<>();

    /** Observers who were offline when the run was stopped: put back when they rejoin. */
    private final Map<UUID, ObserverSnapshot> pendingRejoin = new HashMap<>();
    /** Issue #316: match participants who were offline when they were due back where they stood. */
    private final Map<UUID, ObserverSnapshot> pendingReturn = new HashMap<>();
    /**
     * Issue #316: where each participant this server boarded stood before, also written to
     * {@code <world>/voidcraft/match/held-returns/<uuid>.properties} so that a server which stops before giving it
     * back gives it back on their next join instead of leaving them where a match's ship was.
     */
    private final Map<UUID, ObserverSnapshot> boardedFrom = new HashMap<>();

    /** Observers whose game mode alone is being kept safe, by player: what to put back. */
    private final Map<UUID, ObserverSnapshot> securing = new HashMap<>();

    /** Secured observers who were offline when the run stopped: put back when they rejoin. */
    private final Map<UUID, ObserverSnapshot> pendingSecureRejoin = new HashMap<>();

    /** Secured observers carried to another dimension who left while the run stood: secured again when they rejoin. */
    private final dev.voidcraft.application.scenario.CarriedObservers carried =
            new dev.voidcraft.application.scenario.CarriedObservers();

    /** The one active ship guard, if any. */
    private volatile Guard guard;

    /** What answers {@link #reservedContent}: the space content runtime, once the server has one. */
    private volatile BiFunction<DimensionKey, BlockRegion, Optional<String>> contentGuard =
            (dimension, region) -> Optional.empty();

    /** One player kept off one volume. */
    private record Guard(UUID player, DimensionKey dimension, BlockRegion volume) {
    }

    public FabricScenarioStage(MinecraftServer server, ScenarioShipFactory ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        registerHooks();
        current = this;
    }

    /**
     * An observer who leaves is put back before the server saves them, so nobody ever logs back in
     * as a spectator hanging over a battlefield; and one who was offline when the run was stopped is
     * put back when they rejoin. Registered once per process; each hook acts on the current server's
     * stage.
     */
    private static synchronized void registerHooks() {
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.leaving(handler.getPlayer());
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            FabricScenarioStage stage = current;
            if (stage != null && stage.server == server) {
                stage.joined(handler.getPlayer());
            }
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) ->
                !guarded(level, player, pos));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                guarded(level, player, pos) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) ->
                guarded(level, player, hitResult.getBlockPos()) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    /**
     * Whether a scenario is guarding this exact position from this exact player right now.
     *
     * <p>Checked directly against the current server's stage rather than through any scenario
     * object, because these are global Fabric callbacks registered once per process: any world
     * event, on any server this process ever hosts, runs through here.
     */
    private static boolean guarded(Level level, Player player, BlockPos pos) {
        FabricScenarioStage stage = current;
        if (stage == null || level.isClientSide() || !(level instanceof ServerLevel serverLevel)
                || serverLevel.getServer() != stage.server) {
            return false;
        }
        Guard active = stage.guard;
        if (active == null || !active.player().equals(player.getUUID())) {
            return false;
        }
        ResourceLocation here = serverLevel.dimension().location();
        if (!here.getNamespace().equals(active.dimension().namespace())
                || !here.getPath().equals(active.dimension().path())) {
            return false;
        }
        BlockCell min = active.volume().min();
        BlockCell max = active.volume().max();
        return pos.getX() >= min.x() && pos.getX() <= max.x()
                && pos.getY() >= min.y() && pos.getY() <= max.y()
                && pos.getZ() >= min.z() && pos.getZ() <= max.z();
    }

    private void leaving(ServerPlayer player) {
        ObserverSnapshot snapshot = observing.remove(player.getUUID());
        if (snapshot != null && apply(player, snapshot)) {
            LOGGER.info("scenario observer {} left; put back where they were before they are saved",
                    player.getGameProfile().getName());
        }
        ObserverSnapshot secured = securing.remove(player.getUUID());
        if (secured != null) {
            applyGameMode(player, secured);
            LOGGER.info("scenario observer {} left; game mode put back before they are saved",
                    player.getGameProfile().getName());
            // Carried to the fight's dimension, they are saved there in their own game mode; if they come back
            // while the run stands, they are its observer again rather than standing in Survival in vacuum.
            carried.leaving(player.getUUID(), Optional.of(secured),
                    boardedFrom.containsKey(player.getUUID()) && !pendingReturn.containsKey(player.getUUID()));
        }
    }

    private void joined(ServerPlayer player) {
        ObserverSnapshot pending = pendingReturn.remove(player.getUUID());
        // Or a match on a server that stopped boarded them and never gave their place back.
        ObserverSnapshot owed = pending != null || boardedFrom.containsKey(player.getUUID()) ? pending
                : readReturn(player.getUUID()).orElse(null);
        if (owed != null) {
            // As below: never across dimensions inside the join itself.
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(owed.player());
                if (online != null && returnPlayerAcross(owed)) {
                    online.sendSystemMessage(Component.literal("The match or scenario you were in has ended; you are"
                            + " back where you stood before it."));
                }
            });
        }
        carried.joining(player.getUUID()).ifPresent(again -> server.execute(() -> {
            // After the join, as below; within VacuumExposure's ten-tick grace, so they take no harm meanwhile.
            ServerPlayer online = server.getPlayerList().getPlayer(again.player());
            if (online != null) {
                securing.put(again.player(), again);
                online.setGameMode(GameType.CREATIVE);
                LOGGER.info("scenario observer {} rejoined while the run stands; made its observer again",
                        online.getGameProfile().getName());
                online.sendSystemMessage(Component.literal("The scenario you were watching is still running; you are"
                        + " its observer again, in Creative. /voidcraftdev scenario stop puts you back."));
            }
        }));
        ObserverSnapshot snapshot = pendingRejoin.remove(player.getUUID());
        if (snapshot != null) {
            // JOIN fires inside placeNewPlayer, before the player is added to their level; moving
            // them across dimensions there would add them to two. Do it once the join has finished.
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
                if (online != null && apply(online, snapshot)) {
                    online.sendSystemMessage(Component.literal("The scenario you were watching was stopped; you are"
                            + " back where you were when it started."));
                }
            });
        }
        ObserverSnapshot secured = pendingSecureRejoin.remove(player.getUUID());
        if (secured != null) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(secured.player());
                if (online != null) {
                    applyGameMode(online, secured);
                    online.sendSystemMessage(Component.literal("The scenario you were watching was stopped; your"
                            + " game mode is back to what it was."));
                }
            });
        }
    }

    private java.nio.file.Path returnFile(UUID player) {
        return server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("voidcraft")
                .resolve("match").resolve("held-returns").resolve(player + ".properties");
    }

    private void writeReturn(ObserverSnapshot snapshot) {
        java.util.Properties out = new java.util.Properties();
        out.setProperty("dimension", snapshot.dimension().namespace() + ":" + snapshot.dimension().path());
        out.setProperty("x", Double.toString(snapshot.position().x()));
        out.setProperty("y", Double.toString(snapshot.position().y()));
        out.setProperty("z", Double.toString(snapshot.position().z()));
        out.setProperty("yaw", Float.toString(snapshot.yaw()));
        out.setProperty("pitch", Float.toString(snapshot.pitch()));
        out.setProperty("gameMode", snapshot.gameMode());
        java.nio.file.Path file = returnFile(snapshot.player());
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            try (java.io.OutputStream stream = java.nio.file.Files.newOutputStream(temporary)) {
                out.store(stream, "Where a match participant stood before boarding (Issue #316)");
            }
            java.nio.file.Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.io.IOException failed) {
            LOGGER.error("could not write {}; a server stop before the match ends leaves {} where they are", file,
                    snapshot.player(), failed);
        }
    }

    private void deleteReturn(UUID player) {
        try {
            java.nio.file.Files.deleteIfExists(returnFile(player));
        } catch (java.io.IOException failed) {
            LOGGER.error("could not delete {}", returnFile(player), failed);
        }
    }

    private Optional<ObserverSnapshot> readReturn(UUID player) {
        java.nio.file.Path file = returnFile(player);
        if (!java.nio.file.Files.isRegularFile(file)) {
            return Optional.empty();
        }
        java.util.Properties in = new java.util.Properties();
        try (java.io.InputStream stream = java.nio.file.Files.newInputStream(file)) {
            in.load(stream);
            String[] dimension = in.getProperty("dimension", "minecraft:overworld").split(":", 2);
            return Optional.of(new ObserverSnapshot(player, new DimensionKey(dimension[0], dimension[1]),
                    new WorldPoint(Double.parseDouble(in.getProperty("x")), Double.parseDouble(in.getProperty("y")),
                            Double.parseDouble(in.getProperty("z"))),
                    Float.parseFloat(in.getProperty("yaw", "0")), Float.parseFloat(in.getProperty("pitch", "0")),
                    in.getProperty("gameMode", "survival")));
        } catch (java.io.IOException | RuntimeException unreadable) {
            LOGGER.error("could not read {}; {} is left where they are", file, player, unreadable);
            return Optional.empty();
        }
    }

    @Override
    public Optional<BuildLimits> buildLimits(DimensionKey dimension) {
        ServerLevel level = level(dimension);
        return level == null ? Optional.empty()
                : Optional.of(new BuildLimits(level.getMinBuildHeight(), level.getMaxBuildHeight(),
                        level.dimensionType().hasCeiling()));
    }

    @Override
    public boolean withinWorldBorder(DimensionKey dimension, BlockRegion region) {
        ServerLevel level = level(dimension);
        var min = region.min();
        var max = region.max();
        return level != null && level.getWorldBorder().isWithinBounds(new BlockPos(min.x(), min.y(), min.z()))
                && level.getWorldBorder().isWithinBounds(new BlockPos(max.x(), max.y(), max.z()));
    }

    @Override
    public boolean areaLoaded(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return false;
        }
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!level.hasChunk(cx, cz) || !level.areEntitiesLoaded(ChunkPos.asLong(cx, cz))) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public boolean finishLoading(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        if (areaLoaded(dimension, minX, minZ, maxX, maxZ)) {
            return true;
        }
        ServerLevel level = level(dimension);
        if (level == null) {
            return false;
        }
        // The level's own queue of main-thread chunk work (reading chunks, making them whole, showing their entities),
        // run as vanilla runs it between ticks and from inside any getChunk that must wait: here, within this tick's
        // share, waiting within it for each step the chunk sorter delivers.
        chunkWork.spend(server.getTickCount(), () -> level.getChunkSource().pollTask(),
                () -> areaLoaded(dimension, minX, minZ, maxX, maxZ));
        return areaLoaded(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public OptionalInt highestSurface(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return OptionalInt.empty();
        }
        // getHeight answers the build floor for a chunk that is not loaded rather than loading
        // it, which would read as empty sky over whatever is really there: refuse instead.
        if (!areaLoaded(dimension, minX, minZ, maxX, maxZ)) {
            return OptionalInt.empty();
        }
        int highest = Integer.MIN_VALUE;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                highest = Math.max(highest, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1);
            }
        }
        return highest == Integer.MIN_VALUE ? OptionalInt.empty() : OptionalInt.of(highest);
    }

    /**
     * Sets what {@link #reservedContent} asks: the space content runtime, which knows the objects a heightmap
     * cannot see until they are realized.
     *
     * @param guard answers whether unrealized space content reaches into a volume
     */
    public void contentGuard(BiFunction<DimensionKey, BlockRegion, Optional<String>> guard) {
        this.contentGuard = Objects.requireNonNull(guard, "guard");
    }

    @Override
    public Optional<String> reservedContent(DimensionKey dimension, BlockRegion region) {
        return contentGuard.apply(dimension, region);
    }

    @Override
    public Optional<String> obstruction(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        Optional<String> entity = occupant(dimension, region, except);
        if (entity.isPresent()) {
            return entity;
        }
        return ships.shipIntersecting(dimension, region.min().x(), region.min().y(), region.min().z(),
                region.max().x(), region.max().y(), region.max().z());
    }

    @Override
    public Optional<String> occupant(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return Optional.of("the dimension is not loaded");
        }
        AABB box = new AABB(region.min().x(), region.min().y(), region.min().z(),
                region.max().x() + 1.0, region.max().y() + 1.0, region.max().z() + 1.0);
        List<net.minecraft.world.entity.Entity> found = level.getEntities((net.minecraft.world.entity.Entity) null, box,
                entity -> except.map(uuid -> !entity.getUUID().equals(uuid)).orElse(true));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        net.minecraft.world.entity.Entity first = found.get(0);
        return Optional.of(found.size() + " entit" + (found.size() == 1 ? "y" : "ies") + ", first "
                + BuiltInRegistries.ENTITY_TYPE.getKey(first.getType()) + " at "
                + first.blockPosition().toShortString());
    }

    @Override
    public boolean touchesShipyard(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (ships.isShipyardChunk(dimension, cx, cz)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public ForcedChunks forceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return force(dimension, minX, minZ, maxX, maxZ, true);
    }

    @Override
    public ForcedChunks forceLoadInBackground(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return force(dimension, minX, minZ, maxX, maxZ, false);
    }

    @Override
    public boolean readyToForceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return approach.advance(requireLevel(dimension), new ChunkPos(minX >> 4, minZ >> 4),
                new ChunkPos(maxX >> 4, maxZ >> 4), server.getTickCount());
    }

    /**
     * Forces every chunk of a rectangle. {@link ServerLevel#setChunkForced} also loads each chunk it adds, in this
     * tick, on this thread: for an arena of 2,436 chunks that was one tick of 8 to 11 s (task #54). In the
     * background it does what {@code setChunkForced} does less that load: the chunk joins the world's saved forced
     * set, exactly as before, and its FORCED ticket loads it on the chunk system's own threads and in the server's
     * spare time. {@link #release} un-forces either the same way.
     */
    private ForcedChunks force(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ, boolean now) {
        ServerLevel level = requireLevel(dimension);
        int chunks = ((maxX >> 4) - (minX >> 4) + 1) * ((maxZ >> 4) - (minZ >> 4) + 1);
        if (chunks > MAX_FORCED_CHUNKS) {
            throw new ScenarioStageException("refusing to force-load " + chunks + " chunks at once");
        }
        if (totalForced + chunks > MAX_TOTAL_FORCED_CHUNKS) {
            throw new ScenarioStageException("refusing to force-load " + chunks + " more chunks: " + totalForced
                    + " are already forced and a scenario may hold at most " + MAX_TOTAL_FORCED_CHUNKS);
        }
        List<Long> forced = new ArrayList<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long packed = ChunkPos.asLong(cx, cz);
                if (level.getForcedChunks().contains(packed)) {
                    continue;
                }
                if (now) {
                    level.setChunkForced(cx, cz, true);
                } else {
                    ForcedChunksSavedData saved = level.getDataStorage().computeIfAbsent(
                            ForcedChunksSavedData::load, ForcedChunksSavedData::new, ForcedChunksSavedData.FILE_ID);
                    saved.getChunks().add(packed);
                    saved.setDirty(true);
                    level.getChunkSource().updateChunkForced(new ChunkPos(cx, cz), true);
                }
                forced.add(packed);
            }
        }
        totalForced += forced.size();
        return new ForcedChunks(dimension, forced);
    }

    @Override
    public void release(ForcedChunks forced) {
        ServerLevel level = level(forced.dimension());
        if (level == null) {
            return;
        }
        for (long packed : forced.chunks()) {
            level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), false);
        }
        totalForced = Math.max(0, totalForced - forced.chunks().size());
    }

    @Override
    public LaidPad layPad(DimensionKey dimension, BlockRegion region, BlockTypeId block) {
        ServerLevel level = requireLevel(dimension);
        if (region.cellCount() > MAX_PAD_CELLS) {
            throw new ScenarioStageException("a pad may cover at most " + MAX_PAD_CELLS + " cells");
        }
        BlockState state = state(block);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        forEach(region, (x, y, z) -> {
            pos.set(x, y, z);
            if (!level.getBlockState(pos).isAir()) {
                throw new ScenarioStageException("the pad at " + region.min() + ".." + region.max()
                        + " would replace " + BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock())
                        + " at " + x + " " + y + " " + z + "; nothing was placed");
            }
        });
        forEach(region, (x, y, z) -> level.setBlock(pos.set(x, y, z), state, Block.UPDATE_CLIENTS));
        return new LaidPad(dimension, region, block);
    }

    @Override
    public int removePad(LaidPad pad) {
        ServerLevel level = level(pad.dimension());
        if (level == null) {
            return 0;
        }
        Block block = state(pad.block()).getBlock();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] cleared = new int[1];
        forEach(pad.region(), (x, y, z) -> {
            if (level.getBlockState(pos.set(x, y, z)).is(block)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                cleared[0]++;
            }
        });
        return cleared[0];
    }

    @Override
    public PlateTicket spawnPlate(DimensionKey dimension, int centreX, int centreY, int centreZ) {
        return ships.spawnPlate(dimension, centreX, centreY, centreZ);
    }

    @Override
    public Optional<ShipKey> shipOf(PlateTicket ticket) {
        return ships.shipOf(ticket);
    }

    @Override
    public boolean nameShip(ShipKey ship, String name) {
        return ships.nameShip(ship, name);
    }

    @Override
    public ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box) {
        return ships.keepLoaded(ship, box);
    }

    @Override
    public boolean holdStill(ShipKey ship, HoldOwner owner, boolean still) {
        return ships.holdStill(ship, owner, still);
    }

    @Override
    public boolean deleteShip(PlateTicket ticket) {
        return ships.deleteShip(ticket.engineShipId());
    }

    @Override
    public boolean turnShip(ShipKey ship, double yawDegrees) {
        return ships.turnShip(ship, yawDegrees);
    }

    @Override
    public List<Long> engineShipsNamedWithPrefix(String prefix) {
        return ships.shipsNamedWithPrefix(prefix);
    }

    @Override
    public int engineShipCount() {
        return ships.engineShipCount();
    }

    @Override
    public Optional<ShipyardClaim> shipyardOf(PlateTicket ticket) {
        return ships.shipyardOf(ticket.engineShipId());
    }

    /** Chunk columns in one region file along each axis. */
    private static final int REGION_CHUNKS = 32;

    @Override
    public Purge purgeShipyard(ShipyardClaim claim) {
        Objects.requireNonNull(claim, "claim");
        // Only a claim made of whole region files may be touched: a region file reaching outside it could hold another
        // ship's chunks, or the world's. Valkyrien Skies' claims are 256 chunks square and aligned to 256.
        if (Math.floorMod(claim.minChunkX(), REGION_CHUNKS) != 0 || Math.floorMod(claim.minChunkZ(), REGION_CHUNKS) != 0
                || Math.floorMod(claim.maxChunkX() + 1, REGION_CHUNKS) != 0
                || Math.floorMod(claim.maxChunkZ() + 1, REGION_CHUNKS) != 0) {
            return new Purge(Purge.Status.UNSUPPORTED, 0, 0L, "claim " + claim + " is not made of whole region files");
        }
        ServerLevel level = level(claim.dimension());
        if (level == null) {
            return new Purge(Purge.Status.WAITING, 0, 0L, claim.dimension() + " is not loaded");
        }
        net.minecraft.server.level.ChunkMap map = level.getChunkSource().chunkMap;
        net.minecraft.world.level.chunk.storage.IOWorker worker =
                ((dev.voidcraft.adapter.fabric.match.mixin.ChunkStorageAccessor) map).voidcraft$worker();
        dev.voidcraft.adapter.fabric.match.mixin.IOWorkerAccessor io =
                (dev.voidcraft.adapter.fabric.match.mixin.IOWorkerAccessor) worker;
        dev.voidcraft.adapter.fabric.match.mixin.RegionFileStorageAccessor storage =
                (dev.voidcraft.adapter.fabric.match.mixin.RegionFileStorageAccessor) (Object) io.voidcraft$storage();
        java.nio.file.Path folder = storage.voidcraft$folder();
        if (ships.claimInUse(claim)) {
            // A claim the engine has given a ship again (its allocator is saved only when the world is, so a crash
            // can hand a listed claim out twice) is hers now: it is never purged.
            return new Purge(Purge.Status.UNSUPPORTED, 0, 0L, "claim " + claim + " is held by a live ship");
        }
        List<int[]> regions = new ArrayList<>();
        for (int[] region : regionsOf(claim)) {
            if (java.nio.file.Files.exists(folder.resolve(regionName(region[0], region[1])))) {
                regions.add(region);
            }
        }
        if (regions.isEmpty()) {
            return new Purge(Purge.Status.PURGED, 0, 0L, "no region file of " + claim + " is saved");
        }
        dev.voidcraft.adapter.fabric.match.mixin.ChunkMapInvoker held =
                (dev.voidcraft.adapter.fabric.match.mixin.ChunkMapInvoker) map;
        for (int[] region : regions) {
            for (int cx = region[0] * REGION_CHUNKS; cx < (region[0] + 1) * REGION_CHUNKS; cx++) {
                for (int cz = region[1] * REGION_CHUNKS; cz < (region[1] + 1) * REGION_CHUNKS; cz++) {
                    long chunk = ChunkPos.asLong(cx, cz);
                    if (held.voidcraft$getUpdatingChunkIfPresent(chunk) != null
                            || held.voidcraft$visibleChunkMap().containsKey(chunk)
                            || held.voidcraft$pendingUnloads().containsKey(chunk)
                            || held.voidcraft$toDrop().contains(chunk)) {
                        return new Purge(Purge.Status.WAITING, 0, 0L, "chunk " + cx + "," + cz + " of " + claim
                                + " is still loaded");
                    }
                }
            }
        }
        // A chunk leaves the unload queue only once its save is queued on the worker, so every pending write reaches
        // its file first; then the worker's own thread, the only one that touches its cache of open region files,
        // closes each file of the claim and deletes it.
        map.flushWorker();
        long[] bytes = new long[1];
        Integer deleted = io.<Integer>voidcraft$submitTask(() -> {
            int count = 0;
            try {
                for (int[] region : regions) {
                    long key = ChunkPos.asLong(region[0], region[1]);
                    net.minecraft.world.level.chunk.storage.RegionFile open =
                            storage.voidcraft$regionCache().remove(key);
                    if (open != null) {
                        open.close();
                    }
                    // Vanilla reads and fills this cache only while holding its monitor, from world-generation threads.
                    var blender = io.voidcraft$regionCacheForBlender();
                    synchronized (blender) {
                        blender.remove(key);
                    }
                    java.nio.file.Path file = folder.resolve(regionName(region[0], region[1]));
                    if (java.nio.file.Files.exists(file)) {
                        bytes[0] += java.nio.file.Files.size(file);
                        java.nio.file.Files.delete(file);
                        count++;
                    }
                }
                return com.mojang.datafixers.util.Either.left(count);
            } catch (java.io.IOException | RuntimeException failed) {
                return com.mojang.datafixers.util.Either.right(failed);
            }
        }).join();
        LOGGER.info("Voidcraft purged {} saved region file(s), {} bytes, of the deleted ship's shipyard {}", deleted,
                bytes[0], claim);
        return new Purge(Purge.Status.PURGED, deleted, bytes[0], deleted + " region file(s), " + bytes[0] + " bytes");
    }

    /**
     * The region files wholly inside a claim, as {@code {regionX, regionZ}}: floor division on both axes (a shipyard's
     * x is negative on every server), and every region checked to lie inside the claim before it is returned.
     *
     * @param claim a region-aligned claim
     * @return its region files' coordinates
     * @throws IllegalStateException if the arithmetic ever names a region reaching outside the claim
     */
    static List<int[]> regionsOf(ShipyardClaim claim) {
        List<int[]> regions = new ArrayList<>();
        for (int rx = Math.floorDiv(claim.minChunkX(), REGION_CHUNKS);
                rx <= Math.floorDiv(claim.maxChunkX(), REGION_CHUNKS); rx++) {
            for (int rz = Math.floorDiv(claim.minChunkZ(), REGION_CHUNKS);
                    rz <= Math.floorDiv(claim.maxChunkZ(), REGION_CHUNKS); rz++) {
                if (rx * REGION_CHUNKS < claim.minChunkX() || (rx + 1) * REGION_CHUNKS - 1 > claim.maxChunkX()
                        || rz * REGION_CHUNKS < claim.minChunkZ() || (rz + 1) * REGION_CHUNKS - 1 > claim.maxChunkZ()) {
                    throw new IllegalStateException("region " + rx + "," + rz + " reaches outside " + claim);
                }
                regions.add(new int[] {rx, rz});
            }
        }
        return regions;
    }

    private static String regionName(int regionX, int regionZ) {
        return "r." + regionX + "." + regionZ + ".mca";
    }

    @Override
    public int removeTaggedEntities(String tag, Optional<String> unless) {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(unless, "unless");
        List<net.minecraft.world.entity.Entity> doomed = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                if (!(entity instanceof Player) && entity.getTags().contains(tag)
                        && unless.map(spare -> !entity.getTags().contains(spare)).orElse(true)) {
                    doomed.add(entity);
                }
            }
        }
        // Collected first and removed after: a level's entity list must not change while it is being iterated.
        for (net.minecraft.world.entity.Entity entity : doomed) {
            LOGGER.info("Voidcraft removed tagged entity {} ({}) at {}", entity.getStringUUID(),
                    BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()), entity.blockPosition());
            entity.discard();
        }
        return doomed.size();
    }

    @Override
    public int countTaggedEntities(String tag) {
        Objects.requireNonNull(tag, "tag");
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                if (!(entity instanceof Player) && entity.getTags().contains(tag)) {
                    count++;
                }
            }
        }
        return count;
    }

    @Override
    public List<Long> forcedChunks(DimensionKey dimension) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return List.of();
        }
        List<Long> chunks = new ArrayList<>();
        level.getForcedChunks().forEach((long packed) -> chunks.add(packed));
        return chunks;
    }

    @Override
    public Optional<ObserverSnapshot> captureObserver(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        ObserverSnapshot snapshot = snapshotOf(online);
        observing.put(player, snapshot);
        return Optional.of(snapshot);
    }

    @Override
    public Optional<WorldPoint> observerPosition(UUID player, DimensionKey dimension) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        ServerLevel level = level(dimension);
        if (online == null || level == null || online.serverLevel() != level) {
            return Optional.empty();
        }
        return Optional.of(new WorldPoint(online.getX(), online.getY(), online.getZ()));
    }

    private static ObserverSnapshot snapshotOf(ServerPlayer online) {
        ResourceLocation dimension = online.serverLevel().dimension().location();
        return new ObserverSnapshot(online.getUUID(),
                new DimensionKey(dimension.getNamespace(), dimension.getPath()),
                new WorldPoint(online.getX(), online.getY(), online.getZ()),
                online.getYRot(), online.getXRot(), online.gameMode.getGameModeForPlayer().getName());
    }

    @Override
    public boolean placeObserver(UUID player, DimensionKey dimension, WorldPoint eye, WorldPoint lookAt) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        ServerLevel level = level(dimension);
        if (online == null || level == null || !observing.containsKey(player) || online.serverLevel() != level) {
            // Offline, already handed back, or gone to another dimension: leave them be.
            return false;
        }
        // Spectator: the observer cannot be struck, suffocated or knocked off, and cannot touch the
        // battlefield by accident. The previous mode comes back on stop.
        online.setGameMode(GameType.SPECTATOR);
        double dx = lookAt.x() - eye.x();
        double dy = lookAt.y() - eye.y();
        double dz = lookAt.z() - eye.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        online.teleportTo(level, eye.x(), eye.y() - online.getEyeHeight(), eye.z(), yaw, pitch);
        return true;
    }

    @Override
    public Optional<ObserverSnapshot> boardPlayer(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        ServerLevel level = level(dimension);
        if (online == null || level == null || online.serverLevel() != level) {
            return Optional.empty();
        }
        ObserverSnapshot before = snapshotOf(online);
        double eyeY = feet.y() + online.getEyeHeight();
        double dx = lookAt.x() - feet.x();
        double dy = lookAt.y() - eyeY;
        double dz = lookAt.z() - feet.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        online.stopRiding();
        online.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        online.fallDistance = 0.0f;
        online.teleportTo(level, feet.x(), feet.y(), feet.z(), yaw, pitch);
        return Optional.of(before);
    }

    @Override
    public Optional<ObserverSnapshot> boardPlayerAcross(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        ServerLevel level = level(dimension);
        if (online == null || level == null) {
            return Optional.empty();
        }
        ObserverSnapshot before = snapshotOf(online);
        double eyeY = feet.y() + online.getEyeHeight();
        double dx = lookAt.x() - feet.x();
        double dy = lookAt.y() - eyeY;
        double dz = lookAt.z() - feet.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        if (!boardedFrom.containsKey(player)) {
            boardedFrom.put(player, before);
            writeReturn(before);
        }
        // Bug 7 (2026-12-28): which place a later return goes back to, and whether this crosses dimensions.
        LOGGER.info("SCENARIO-BOARD player={} from={} {} to={} {} crossDimension={} returnTo={} {}",
                online.getGameProfile().getName(), before.dimension(), before.position(), dimension, feet,
                !before.dimension().equals(dimension), boardedFrom.get(player).dimension(),
                boardedFrom.get(player).position());
        online.stopRiding();
        online.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        online.fallDistance = 0.0f;
        // ServerPlayer.teleportTo changes dimension itself when the level is another one.
        online.teleportTo(level, feet.x(), feet.y(), feet.z(), yaw, pitch);
        return Optional.of(before);
    }

    @Override
    public boolean returnPlayerAcross(ObserverSnapshot snapshot) {
        ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
        ServerLevel level = level(snapshot.dimension());
        if (level == null) {
            return false;
        }
        if (online == null) {
            // Moved back when they next join this server, not left where the match's ship was.
            pendingReturn.put(snapshot.player(), snapshot);
            return false;
        }
        pendingReturn.remove(snapshot.player());
        boardedFrom.remove(snapshot.player());
        deleteReturn(snapshot.player());
        ResourceLocation from = online.serverLevel().dimension().location();
        LOGGER.info("SCENARIO-RETURN player={} from={} ({}, {}, {}) to={} {} crossDimension={}",
                online.getGameProfile().getName(), from, Math.round(online.getX()), Math.round(online.getY()),
                Math.round(online.getZ()), snapshot.dimension(), snapshot.position(),
                online.serverLevel() != level);
        online.stopRiding();
        online.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        online.fallDistance = 0.0f;
        online.teleportTo(level, snapshot.position().x(), snapshot.position().y(), snapshot.position().z(),
                snapshot.yaw(), snapshot.pitch());
        return true;
    }

    @Override
    public boolean returnPlayer(ObserverSnapshot snapshot) {
        ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
        ServerLevel level = level(snapshot.dimension());
        if (online == null || level == null || online.serverLevel() != level) {
            return false;
        }
        online.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        online.fallDistance = 0.0f;
        online.teleportTo(level, snapshot.position().x(), snapshot.position().y(), snapshot.position().z(),
                snapshot.yaw(), snapshot.pitch());
        return true;
    }

    @Override
    public boolean restoreObserver(ObserverSnapshot snapshot) {
        if (observing.remove(snapshot.player()) == null) {
            // Put back already, when they left.
            return true;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
        if (online == null) {
            pendingRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        return apply(online, snapshot);
    }

    @Override
    public Optional<ObserverSnapshot> secureObserver(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        ObserverSnapshot snapshot = snapshotOf(online);
        securing.put(player, snapshot);
        online.setGameMode(GameType.CREATIVE);
        return Optional.of(snapshot);
    }

    @Override
    public boolean restoreObserverGameMode(ObserverSnapshot snapshot) {
        if (securing.remove(snapshot.player()) == null) {
            // Put back already, when they left; the run lets them go, so they are not secured again.
            carried.released(snapshot.player());
            return true;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(snapshot.player());
        if (online == null) {
            pendingSecureRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        applyGameMode(online, snapshot);
        return true;
    }

    @Override
    public void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume) {
        guard = new Guard(player, dimension, volume);
    }

    @Override
    public void clearObserverGuard() {
        guard = null;
    }

    private boolean apply(ServerPlayer player, ObserverSnapshot snapshot) {
        ServerLevel level = level(snapshot.dimension());
        if (level == null) {
            return false;
        }
        GameType mode = GameType.byName(snapshot.gameMode(), GameType.SURVIVAL);
        player.teleportTo(level, snapshot.position().x(), snapshot.position().y(), snapshot.position().z(),
                snapshot.yaw(), snapshot.pitch());
        player.setGameMode(mode);
        return true;
    }

    private static void applyGameMode(ServerPlayer player, ObserverSnapshot snapshot) {
        player.setGameMode(GameType.byName(snapshot.gameMode(), GameType.SURVIVAL));
    }

    @Override
    public void announce(Optional<UUID> player, String line) {
        LOGGER.info("{}", line);
        player.map(uuid -> server.getPlayerList().getPlayer(uuid))
                .ifPresent(online -> online.sendSystemMessage(Component.literal(line)));
    }

    @Override
    public void caption(Optional<UUID> player, dev.voidcraft.contract.scenario.ScenarioCaption caption) {
        player.map(uuid -> server.getPlayerList().getPlayer(uuid))
                .ifPresent(online -> ScenarioCaptionPacket.send(online, caption));
    }

    @Override
    public OptionalLong lastServerTickNanos() {
        return lastCompletedTickNanos(server.tickTimes, server.getTickCount());
    }

    /**
     * Reads the server's own ring of tick times while a tick runs. The server counts a tick as it starts and writes its
     * time as it ends, so the last one written is the tick before the count (Issue #473).
     */
    static OptionalLong lastCompletedTickNanos(long[] times, int tickCount) {
        return times == null || times.length == 0 || tickCount < 2
                ? OptionalLong.empty()
                : OptionalLong.of(times[Math.floorMod(tickCount - 1, times.length)]);
    }

    // -----------------------------------------------------------------

    private interface CellVisitor {
        void visit(int x, int y, int z);
    }

    private static void forEach(BlockRegion region, CellVisitor visitor) {
        BlockCell min = region.min();
        BlockCell max = region.max();
        for (int y = min.y(); y <= max.y(); y++) {
            for (int x = min.x(); x <= max.x(); x++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    visitor.visit(x, y, z);
                }
            }
        }
    }

    private static BlockState state(BlockTypeId block) {
        ResourceLocation id = new ResourceLocation(block.namespace(), block.path());
        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            throw new ScenarioStageException("no block " + id);
        }
        return BuiltInRegistries.BLOCK.get(id).defaultBlockState();
    }

    @Override
    public void configurePilotChair(DimensionKey dimension, BlockCell chair,
            dev.voidcraft.model.helm.PilotControlStyle style) {
        ServerLevel level = requireLevel(dimension);
        BlockPos position = new BlockPos(chair.x(), chair.y(), chair.z());
        if (!level.hasChunkAt(position)) {
            throw new ScenarioStageException("pilot chair chunk is not loaded: " + chair);
        }
        var state = level.getBlockState(position);
        if (!(state.getBlock() instanceof dev.voidcraft.adapter.fabric.seat.CommandSeatBlock)) {
            throw new ScenarioStageException("no pilot chair at " + chair);
        }
        level.setBlock(position, state.setValue(dev.voidcraft.adapter.fabric.seat.CommandSeatBlock.FLIGHT_STYLE,
                style.id()).setValue(dev.voidcraft.adapter.fabric.seat.CommandSeatBlock.FLIGHT_COMPARISON, true),
                net.minecraft.world.level.block.Block.UPDATE_ALL);
    }

    private ServerLevel requireLevel(DimensionKey dimension) {
        ServerLevel level = level(dimension);
        if (level == null) {
            throw new ScenarioStageException("no loaded level for dimension " + dimension);
        }
        return level;
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation location = level.dimension().location();
            if (location.getNamespace().equals(dimension.namespace())
                    && location.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
